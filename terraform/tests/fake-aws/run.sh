#!/usr/bin/env bash
# Applies everything to a fake AWS on this machine, looks at the result, checks that a second plan is
# empty, and destroys it. Takes a few minutes.
# Needs: pip install 'moto[server]==5.2.7' awscli. Usage: tests/fake-aws/run.sh [demo|production]
set -euo pipefail

environment=${1:-demo}
name=finops-$environment
port=${PORT:-5055}
here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d)
export AWS_ACCESS_KEY_ID=test AWS_SECRET_ACCESS_KEY=test AWS_DEFAULT_REGION=us-east-1 AWS_PAGER=
export AWS_ENDPOINT_URL="http://127.0.0.1:$port" NO_PROXY=127.0.0.1 no_proxy=127.0.0.1

MOTO_IAM_LOAD_MANAGED_POLICIES=true python3 "$here/server.py" "$port" >"$work/server.log" 2>&1 &
server=$!
trap 'kill $server; rm -rf "$work"' EXIT
until aws sts get-caller-identity >/dev/null 2>&1; do sleep 1; done

mkdir "$work/terraform"
tar -C "$here/../.." --exclude=.terraform/providers --exclude='*.tfstate*' --exclude=local.auto.tfvars -cf - . | tar -C "$work/terraform" -xf -
cd "$work/terraform"
printf 'provider "aws" {\n  s3_use_path_style = true\n}\n' | tee bootstrap/fake_override.tf >fake_override.tf
printf 'terraform {\n  backend "local" {}\n}\n' >>fake_override.tf

# S3 puts the account number in front of the host name, which only a proxy can lead back here
run() {
  local log=$work/$1.log
  shift
  AWS_ENDPOINT_URL="http://localhost:$port" HTTP_PROXY="http://127.0.0.1:$port" terraform "$@" -no-color >"$log" 2>&1 || { tail -n 200 "$log"; return 1; }
  grep -E "^(Apply|Destroy) complete|^No changes" "$log" || true
}

export TF_VAR_api_allowed_cidrs='["203.0.113.7/32"]' TF_VAR_dashboard_origins='["https://finops.test"]'
export TF_VAR_cluster_admin_arns='["arn:aws:iam::123456789012:role/admin"]'
settings=(-input=false -var-file="environments/$environment.tfvars")

bootstrap() {
  run bootstrap-init -chdir=bootstrap init -input=false
  run bootstrap-apply -chdir=bootstrap apply -auto-approve -var disposable=true
  run bootstrap-plan -chdir=bootstrap plan -detailed-exitcode -var disposable=true
  run bootstrap-destroy -chdir=bootstrap destroy -auto-approve -var disposable=true
}
echo "== apply"
bootstrap &
bootstrap=$!
run init init -input=false
run apply apply -auto-approve "${settings[@]}"
wait "$bootstrap"

echo "== what is there now"
check() {
  local title=$1 expected=$2 found
  found=$(aws --output text "${@:3}" | tr '\t' ' ')
  [[ $found == "$expected" ]] || { echo "WRONG $title: $found instead of $expected"; exit 1; }
  echo "ok    $title: $found"
}
vpc='cluster.resourcesVpcConfig'
check "API open to" "203.0.113.7/32" eks describe-cluster --name "$name" --query "$vpc.publicAccessCidrs[]"
check "secrets in the cluster encrypted" "secrets" eks describe-cluster --name "$name" --query 'cluster.encryptionConfig[0].resources[]'
check "node groups" "3" eks list-nodegroups --cluster-name "$name" --query 'length(nodegroups)'
# shellcheck disable=SC2016 # AWS knows a version with the name $Latest
check "machine templates with IMDSv2, one hop and an encrypted disk" "3" ec2 describe-launch-template-versions --versions '$Latest' \
  --query "length(LaunchTemplateVersions[].LaunchTemplateData | [?MetadataOptions.HttpTokens=='required' && MetadataOptions.HttpPutResponseHopLimit==\`1\` && BlockDeviceMappings[0].Ebs.Encrypted==\`true\`])"
check "security groups, all without a port that is open to the internet" "True 0" ec2 describe-security-groups --filters "Name=tag:Environment,Values=$environment" \
  --query "[length(SecurityGroups)>=\`2\`, length(SecurityGroups[].IpPermissions[] | [?contains(IpRanges[].CidrIp, '0.0.0.0/0') || contains(Ipv6Ranges[].CidrIpv6, '::/0')])]"
check "retention of the archive" "7" s3api get-object-lock-configuration --bucket "$name-archive-123456789012" \
  --query 'ObjectLockConfiguration.Rule.DefaultRetention.Years'
# The fake speaks HTTP without encryption, which the buckets must refuse
echo test >"$work/file"
if aws s3api put-object --bucket "$name-files-123456789012" --key test --body "$work/file" >/dev/null 2>&1; then
  echo "WRONG a bucket took a file over an unencrypted connection"; exit 1
fi
echo "ok    unencrypted upload refused"
passwords=$(aws secretsmanager get-secret-value --secret-id "finops/$environment/app" --query SecretString --output text)
python3 -c 'import json, sys
state = open("terraform.tfstate").read()
sys.exit(any(password in state for password in json.loads(sys.argv[1]).values()))' "$passwords" || { echo "WRONG a password is in the state"; exit 1; }
echo "ok    no password in the state"

echo "== second plan"
run plan plan -detailed-exitcode "${settings[@]}"

[[ $environment == demo ]] || exit 0 # the settings of production refuse to be destroyed

echo "== destroy, with a file in the locked archive"
aws s3api delete-bucket-policy --bucket "$name-archive-123456789012" # it would refuse the file, see above
aws s3api put-object --bucket "$name-archive-123456789012" --key test --body "$work/file" >/dev/null
version=$(aws s3api list-object-versions --bucket "$name-archive-123456789012" --query 'Versions[0].VersionId' --output text)
if aws s3api delete-object --bucket "$name-archive-123456789012" --key test --version-id "$version" >/dev/null 2>&1; then
  echo "WRONG a file could be deleted from the archive"; exit 1
fi
echo "ok    deleting a file from the archive refused"
run destroy destroy -auto-approve "${settings[@]}"
./leftovers.sh
