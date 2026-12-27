variable "compartment_ocid" {
  description = "Compartment for all resources (the tenancy OCID works for a personal account)."
  type        = string
}

variable "tenancy_ocid" {
  description = "Tenancy OCID, used to list availability domains."
  type        = string
}

variable "region" {
  description = "Home region of the tenancy. Always Free compute only exists there."
  type        = string
}

variable "oci_profile" {
  description = "Profile in ~/.oci/config."
  type        = string
  default     = "DEFAULT"
}

variable "ssh_public_key" {
  description = "Public key allowed to log in as 'ubuntu'."
  type        = string
}

variable "admin_cidr" {
  description = "The only network allowed to use SSH, e.g. 203.0.113.7/32."
  type        = string

  validation {
    condition     = can(cidrhost(var.admin_cidr, 0)) && var.admin_cidr != "0.0.0.0/0"
    error_message = "Use your own address (x.x.x.x/32); SSH must not be open to the internet."
  }
}

variable "availability_domain_index" {
  description = "Try 1 or 2 (in regions that have them) if creation fails with 'Out of host capacity'."
  type        = number
  default     = 0
}

variable "ocpus" {
  description = "Ampere A1 OCPUs. Check the current Always Free allowance before raising this."
  type        = number
  default     = 2
}

variable "memory_gb" {
  description = "Memory in GB. Check the current Always Free allowance before raising this."
  type        = number
  default     = 12
}

variable "k3s_version" {
  description = "Same version CI tests against (K3S_IMAGE in .github/workflows/ci.yml)."
  type        = string
  default     = "v1.35.0+k3s1"
}

variable "argocd_chart_version" {
  description = "argo-cd Helm chart version."
  type        = string
  default     = "10.20.14"
}

variable "repo_url" {
  description = "Git repository ArgoCD deploys from. It must be public, or ArgoCD needs credentials."
  type        = string
  default     = "https://github.com/GuilhermeCosta-Tech/pulse"
}
