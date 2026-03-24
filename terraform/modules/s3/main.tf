# S3 Module — Batch file storage (replaces MinIO in production)

variable "project_name" { type = string }
variable "environment" { type = string }

resource "aws_s3_bucket" "batches" {
  bucket = "${var.project_name}-${var.environment}-batches"

  tags = { Name = "${var.project_name}-batches" }
}

resource "aws_s3_bucket_versioning" "batches" {
  bucket = aws_s3_bucket.batches.id
  versioning_configuration {
    status = "Enabled"
  }
}

resource "aws_s3_bucket_server_side_encryption_configuration" "batches" {
  bucket = aws_s3_bucket.batches.id
  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "aws:kms"
    }
    bucket_key_enabled = true
  }
}

resource "aws_s3_bucket_lifecycle_configuration" "batches" {
  bucket = aws_s3_bucket.batches.id

  rule {
    id     = "archive-old-batches"
    status = "Enabled"

    transition {
      days          = 30
      storage_class = "STANDARD_IA"
    }

    transition {
      days          = 90
      storage_class = "GLACIER"
    }

    expiration {
      days = 365
    }
  }
}

resource "aws_s3_bucket_public_access_block" "batches" {
  bucket = aws_s3_bucket.batches.id

  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

# CORS for pre-signed URL browser uploads
resource "aws_s3_bucket_cors_configuration" "batches" {
  bucket = aws_s3_bucket.batches.id

  cors_rule {
    allowed_headers = ["*"]
    allowed_methods = ["GET", "PUT", "POST"]
    allowed_origins = ["https://dashboard.finops.example.com"]
    expose_headers  = ["ETag"]
    max_age_seconds = 3600
  }
}

output "bucket_name" { value = aws_s3_bucket.batches.id }
output "bucket_arn" { value = aws_s3_bucket.batches.arn }
