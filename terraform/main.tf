# FinOps Reconciliation Engine — Terraform IaC
#
# Provisions the AWS infrastructure for production EKS deployment.
# Uses official terraform-aws-modules for VPC, EKS (matching Excelo production patterns).
#
# Usage:
#   terraform init
#   terraform plan -var-file=environments/production.tfvars
#   terraform apply -var-file=environments/production.tfvars

terraform {
  required_version = ">= 1.10"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 5.0"
    }
    helm = {
      source  = "hashicorp/helm"
      version = "~> 2.0"
    }
    time = {
      source  = "hashicorp/time"
      version = "~> 0.9"
    }
  }

  backend "s3" {
    bucket       = "finops-terraform-state"
    key          = "infrastructure/terraform.tfstate"
    region       = "us-east-1"
    encrypt      = true
    use_lockfile = true # S3 Native Locking (Terraform 1.10+) — no DynamoDB needed
  }
}

provider "aws" {
  region = var.aws_region

  default_tags {
    tags = {
      Project     = "finops-reconciliation-engine"
      Environment = var.environment
      ManagedBy   = "terraform"
    }
  }
}

provider "helm" {
  kubernetes {
    host                   = module.eks.cluster_endpoint
    cluster_ca_certificate = base64decode(module.eks.cluster_ca_cert)
    exec {
      api_version = "client.authentication.k8s.io/v1beta1"
      args        = ["eks", "get-token", "--cluster-name", module.eks.cluster_name]
      command     = "aws"
    }
  }
}

# ── Variables ─────────────────────────────────────────────────
variable "aws_region" {
  description = "AWS region for all resources"
  type        = string
  default     = "us-east-1"
}

variable "environment" {
  description = "Deployment environment (dev, staging, production)"
  type        = string
  default     = "production"
}

variable "project_name" {
  description = "Project name used for resource naming"
  type        = string
  default     = "finops"
}

# ── VPC ───────────────────────────────────────────────────────
module "vpc" {
  source = "./modules/vpc"

  project_name = var.project_name
  environment  = var.environment
  aws_region   = var.aws_region

  vpc_cidr           = "10.0.0.0/16"
  availability_zones = ["${var.aws_region}a", "${var.aws_region}b", "${var.aws_region}c"]
  private_subnets    = ["10.0.1.0/24", "10.0.2.0/24", "10.0.3.0/24"]
  public_subnets     = ["10.0.101.0/24", "10.0.102.0/24", "10.0.103.0/24"]
  database_subnets   = ["10.0.201.0/24", "10.0.202.0/24", "10.0.203.0/24"]
}

# ── EKS Cluster ───────────────────────────────────────────────
module "eks" {
  source = "./modules/eks"

  project_name    = var.project_name
  environment     = var.environment
  vpc_id          = module.vpc.vpc_id
  private_subnets = module.vpc.private_subnet_ids

  cluster_version     = "1.31"
  node_instance_types = ["m5.xlarge", "m5a.xlarge", "m6i.xlarge"]
  node_min_size       = 3
  node_max_size       = 6
  node_desired_size   = 3
}

# ── Helm Addons ───────────────────────────────────────────────
module "addons" {
  source = "./modules/addons"

  cluster_name               = module.eks.cluster_name
  vpc_id                     = module.vpc.vpc_id
  aws_region                 = var.aws_region
  aws_lb_controller_role_arn = module.eks.aws_lb_controller_role_arn
  external_secrets_role_arn  = module.eks.external_secrets_role_arn

  depends_on = [module.eks]
}

# ── RDS PostgreSQL ────────────────────────────────────────────
module "rds" {
  source = "./modules/rds"

  project_name    = var.project_name
  environment     = var.environment
  vpc_id          = module.vpc.vpc_id
  private_subnets = module.vpc.database_subnet_ids
  eks_sg_id       = module.eks.node_security_group_id

  engine_version    = "17"
  instance_class    = "db.r6g.large"
  allocated_storage = 100
  db_name           = "finops"
  multi_az          = true
}

# ── S3 / MinIO Replacement ────────────────────────────────────
module "s3" {
  source = "./modules/s3"

  project_name = var.project_name
  environment  = var.environment
}

# ── Outputs ───────────────────────────────────────────────────
output "vpc_id" {
  value = module.vpc.vpc_id
}

output "eks_cluster_endpoint" {
  value = module.eks.cluster_endpoint
}

output "rds_endpoint" {
  value     = module.rds.endpoint
  sensitive = true
}

output "s3_bucket_name" {
  value = module.s3.bucket_name
}

output "kubeconfig_command" {
  value = "aws eks update-kubeconfig --region ${var.aws_region} --name ${module.eks.cluster_name}"
}
