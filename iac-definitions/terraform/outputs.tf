output "cluster_name" {
  description = "Nome do cluster EKS criado."
  value       = aws_eks_cluster.ebc.name
}

output "cluster_endpoint" {
  description = "Endpoint de acesso ao control plane do EKS."
  value       = aws_eks_cluster.ebc.endpoint
}

output "database_endpoint" {
  description = "Endpoint privado do PostgreSQL."
  value       = aws_db_instance.core.address
}

output "database_secret_arn" {
  description = "ARN do segredo gerenciado pelo RDS para credenciais do banco."
  value       = aws_db_instance.core.master_user_secret[0].secret_arn
  sensitive   = true
}

output "session_table_name" {
  description = "Nome da tabela DynamoDB de sessoes."
  value       = aws_dynamodb_table.sessions.name
}

output "session_table_arn" {
  description = "ARN da tabela DynamoDB de sessoes."
  value       = aws_dynamodb_table.sessions.arn
}

output "session_worker_role_arn" {
  description = "Role IAM para associar ao service account do worker via OIDC."
  value       = aws_iam_role.session_worker.arn
}
