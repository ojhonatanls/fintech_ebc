variable "aws_region" {
  description = "Regiao AWS que recebera a infraestrutura EBC."
  type        = string
  default     = "sa-east-1"
}

variable "name_prefix" {
  description = "Prefixo curto usado nos nomes dos recursos."
  type        = string
  default     = "ebc-dev"

  validation {
    condition     = can(regex("^[a-z][a-z0-9-]{2,19}$", var.name_prefix))
    error_message = "Use de 3 a 20 caracteres minusculos, iniciando por letra."
  }
}

variable "ambiente" {
  description = "Ambiente do banco ficticio."
  type        = string
  default     = "dev"

  validation {
    condition     = contains(["dev", "staging", "prod"], var.ambiente)
    error_message = "O ambiente deve ser dev, staging ou prod."
  }
}

variable "vpc_cidr" {
  description = "Bloco CIDR privado da VPC."
  type        = string
  default     = "10.40.0.0/16"

  validation {
    condition     = can(cidrhost(var.vpc_cidr, 0))
    error_message = "Informe um bloco CIDR IPv4 valido."
  }
}

variable "cluster_name" {
  description = "Nome exclusivo do cluster EKS."
  type        = string
  default     = "ebc-core-dev"
}

variable "cluster_public_access_cidrs" {
  description = "CIDRs autorizados a acessar o endpoint publico do EKS."
  type        = list(string)

  validation {
    condition = length(var.cluster_public_access_cidrs) > 0 && alltrue([
      for cidr in var.cluster_public_access_cidrs : can(cidrhost(cidr, 0))
    ])
    error_message = "Informe ao menos um CIDR IPv4 permitido para o endpoint EKS."
  }
}

variable "eks_version" {
  description = "Versao Kubernetes suportada pela regiao e conta AWS."
  type        = string
}

variable "node_instance_types" {
  description = "Tipos de instancia dos nos gerenciados do EKS."
  type        = list(string)
  default     = ["t3.small"]
}

variable "node_desired_size" {
  description = "Quantidade inicial de nos do cluster."
  type        = number
  default     = 2
}

variable "node_min_size" {
  description = "Quantidade minima de nos do cluster."
  type        = number
  default     = 2
}

variable "node_max_size" {
  description = "Quantidade maxima de nos do cluster."
  type        = number
  default     = 4

  validation {
    condition     = var.node_max_size >= var.node_min_size
    error_message = "O maximo de nos nao pode ser menor que o minimo."
  }
}

variable "db_engine_version" {
  description = "Versao PostgreSQL suportada pelo RDS na regiao escolhida."
  type        = string
  default     = "16.4"
}

variable "db_instance_class" {
  description = "Classe de instancia do PostgreSQL."
  type        = string
  default     = "db.t4g.micro"
}

variable "db_username" {
  description = "Usuario administrativo inicial do banco."
  type        = string
  default     = "ebc"

  validation {
    condition     = can(regex("^[A-Za-z][A-Za-z0-9_]{2,15}$", var.db_username))
    error_message = "O usuario deve ter de 3 a 16 caracteres alfanumericos ou underscore."
  }
}

variable "db_allocated_storage" {
  description = "Armazenamento inicial do PostgreSQL em GiB."
  type        = number
  default     = 20
}

variable "db_max_allocated_storage" {
  description = "Limite de autoscaling do armazenamento em GiB."
  type        = number
  default     = 100

  validation {
    condition     = var.db_max_allocated_storage >= var.db_allocated_storage
    error_message = "O limite de armazenamento deve ser maior ou igual ao valor inicial."
  }
}

variable "db_multi_az" {
  description = "Habilita instancia standby em outra zona de disponibilidade."
  type        = bool
  default     = false
}

variable "db_backup_days" {
  description = "Retencao automatica de backups em dias."
  type        = number
  default     = 7

  validation {
    condition     = var.db_backup_days >= 1 && var.db_backup_days <= 35
    error_message = "A retencao de backup deve ficar entre 1 e 35 dias."
  }
}

variable "session_table_name" {
  description = "Nome da tabela de sessoes consumida pelo worker Kafka."
  type        = string
  default     = "ebc-sessions"

  validation {
    condition     = can(regex("^[A-Za-z0-9_.-]{3,255}$", var.session_table_name))
    error_message = "O nome da tabela deve conter de 3 a 255 caracteres validos para DynamoDB."
  }
}

variable "session_table_point_in_time_recovery" {
  description = "Ativa recuperacao point-in-time para a tabela de sessoes."
  type        = bool
  default     = false
}

variable "session_worker_namespace" {
  description = "Namespace Kubernetes do worker de sessoes."
  type        = string
  default     = "ebc"

  validation {
    condition     = can(regex("^[a-z0-9]([-a-z0-9]*[a-z0-9])?$", var.session_worker_namespace))
    error_message = "Informe um namespace Kubernetes valido."
  }
}

variable "session_worker_service_account" {
  description = "Service account Kubernetes autorizado a assumir a role do worker."
  type        = string
  default     = "session-worker"

  validation {
    condition     = can(regex("^[a-z0-9]([-a-z0-9]*[a-z0-9])?$", var.session_worker_service_account))
    error_message = "Informe um service account Kubernetes valido."
  }
}
