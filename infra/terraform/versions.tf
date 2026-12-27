terraform {
  required_version = ">= 1.9"

  required_providers {
    oci = {
      source  = "oracle/oci"
      version = "~> 10.1"
    }
  }

  # State is local by default and git-ignored; it contains no credentials. To keep it in OCI Object
  # Storage, create a bucket and use the "oci" backend: https://developer.hashicorp.com/terraform/language/backend/oci
}

# Credentials come from ~/.oci/config (created by `oci setup config`), never from variables.
provider "oci" {
  region              = var.region
  config_file_profile = var.oci_profile
}
