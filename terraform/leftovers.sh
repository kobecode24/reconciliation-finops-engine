#!/usr/bin/env bash
# Lists what still costs money in the region, also what the cluster made without Terraform, for example
# disks and load balancers. Shows everything in the account, not only this project. Ends with 1 if something is left
set -euo pipefail

region=${1:-us-east-1}
export AWS_PAGER=
left=0

look() {
  local title=$1 found
  shift
  # A failed question must not look like an empty answer
  found=$(aws --region "$region" --output text "$@") || { echo "Could not check: $title"; left=1; return; }
  if [[ -n $found && $found != None ]]; then
    printf '%s:\n%s\n' "$title" "$found" | sed '2,$s/^/  /'
    left=1
  fi
}

look "Clusters" eks list-clusters --query 'clusters[]'
look "Machines" ec2 describe-instances --filters Name=instance-state-name,Values=pending,running,stopping,stopped --query 'Reservations[].Instances[].[InstanceId,InstanceType]'
look "NAT gateways" ec2 describe-nat-gateways --filter Name=state,Values=pending,available,deleting --query 'NatGateways[].[NatGatewayId,State]'
look "Load balancers" elbv2 describe-load-balancers --query 'LoadBalancers[].LoadBalancerName'
look "Disks" ec2 describe-volumes --query 'Volumes[].[VolumeId,Size,State]'
look "Snapshots" ec2 describe-snapshots --owner-ids self --query 'Snapshots[].SnapshotId'
look "Public addresses" ec2 describe-addresses --query 'Addresses[].PublicIp'
# shellcheck disable=SC2016 # the backticks belong to the query language of the AWS CLI
look "Buckets of this project" s3api list-buckets --query 'Buckets[?starts_with(Name, `finops-`)].Name'
look "Secrets" secretsmanager list-secrets --query 'SecretList[].Name'
look "Logs" logs describe-log-groups --query 'logGroups[].logGroupName'

# A key that waits for its deletion costs nothing
# shellcheck disable=SC2016
for key in $(aws --region "$region" kms list-aliases --query 'Aliases[?starts_with(AliasName, `alias/finops-`) || starts_with(AliasName, `alias/eks/finops-`)].TargetKeyId' --output text); do
  look "Encryption key" kms describe-key --key-id "$key" --query "KeyMetadata.[KeyId,KeyState]"
done

[[ $left == 0 ]] && echo "Nothing is left."
exit "$left"
