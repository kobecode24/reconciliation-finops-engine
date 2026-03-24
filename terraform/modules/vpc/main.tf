# VPC Module — Uses terraform-aws-modules/vpc for production-grade networking
# Matches Excelo production pattern: 3-AZ, database subnets, EKS-tagged

variable "project_name" { type = string }
variable "environment" { type = string }
variable "aws_region" { type = string }
variable "vpc_cidr" { type = string }
variable "availability_zones" { type = list(string) }
variable "private_subnets" { type = list(string) }
variable "public_subnets" { type = list(string) }
variable "database_subnets" {
  type    = list(string)
  default = []
}

locals {
  cluster_name = "${var.project_name}-eks"
}

module "vpc" {
  source  = "terraform-aws-modules/vpc/aws"
  version = "~> 5.0"

  name = "${var.project_name}-${var.environment}-vpc"
  cidr = var.vpc_cidr

  azs             = var.availability_zones
  public_subnets  = var.public_subnets
  private_subnets = var.private_subnets

  # Database Subnets (Isolated from Internet — RDS only)
  create_database_subnet_group = length(var.database_subnets) > 0
  database_subnets             = var.database_subnets

  # NAT Gateway — single for cost optimization
  enable_nat_gateway = true
  single_nat_gateway = true
  enable_vpn_gateway = false

  # DNS (Required for EKS)
  enable_dns_hostnames = true
  enable_dns_support   = true

  map_public_ip_on_launch = true

  # EKS subnet tags for ALB Controller discovery
  public_subnet_tags = {
    "kubernetes.io/role/elb"                      = 1
    "kubernetes.io/cluster/${local.cluster_name}" = "shared"
  }

  private_subnet_tags = {
    "kubernetes.io/role/internal-elb"             = 1
    "kubernetes.io/cluster/${local.cluster_name}" = "shared"
  }

  tags = {
    Project     = var.project_name
    Environment = var.environment
  }
}

output "vpc_id" { value = module.vpc.vpc_id }
output "private_subnet_ids" { value = module.vpc.private_subnets }
output "public_subnet_ids" { value = module.vpc.public_subnets }
output "database_subnet_ids" {
  value = length(var.database_subnets) > 0 ? module.vpc.database_subnets : module.vpc.private_subnets
}
output "database_subnet_group_name" {
  value = length(var.database_subnets) > 0 ? module.vpc.database_subnet_group_name : ""
}
