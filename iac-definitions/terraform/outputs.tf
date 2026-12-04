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
