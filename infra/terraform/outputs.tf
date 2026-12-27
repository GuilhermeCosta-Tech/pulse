output "public_ip" {
  description = "Point the DNS name of the status page here."
  value       = oci_core_instance.k3s.public_ip
}

output "backup_endpoint" {
  description = "endpointURL for deploy/overlays/prod/database.yaml."
  value       = "https://${data.oci_objectstorage_namespace.this.namespace}.compat.objectstorage.${var.region}.oraclecloud.com"
}

output "ssh_tunnel" {
  description = "Run this, then use kubectl with the kubeconfig copied from the server."
  value       = "ssh -N -L 6443:127.0.0.1:6443 ubuntu@${oci_core_instance.k3s.public_ip}"
}
