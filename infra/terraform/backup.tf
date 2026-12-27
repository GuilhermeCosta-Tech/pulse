data "oci_objectstorage_namespace" "this" {
  compartment_id = var.compartment_ocid
}

# PostgreSQL base backups and WAL, written by CloudNativePG through the S3-compatible API.
resource "oci_objectstorage_bucket" "backups" {
  compartment_id = var.compartment_ocid
  namespace      = data.oci_objectstorage_namespace.this.namespace
  name           = "pulse-backups"
  access_type    = "NoPublicAccess"

  lifecycle {
    prevent_destroy = true
  }
}
