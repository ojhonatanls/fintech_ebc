provider "aws" {
  region = "sa-east-1"
}

resource "aws_eks_cluster" "ebc_cluster" {
  name     = "evolution-bank-prod"
  role_arn = aws_iam_role.ebc_role.arn
}

resource "aws_db_instance" "datomic_db" {
  allocated_storage    = 100
  engine               = "postgres"
  engine_version       = "13.7"
  instance_class       = "db.r5.2xlarge"
  identifier           = "ebc-datomic-primary"
}
