resource "oci_core_vcn" "pulse" {
  compartment_id = var.compartment_ocid
  display_name   = "pulse"
  cidr_blocks    = ["10.0.0.0/16"]
  dns_label      = "pulse"
}

resource "oci_core_internet_gateway" "pulse" {
  compartment_id = var.compartment_ocid
  vcn_id         = oci_core_vcn.pulse.id
  display_name   = "pulse"
}

resource "oci_core_route_table" "public" {
  compartment_id = var.compartment_ocid
  vcn_id         = oci_core_vcn.pulse.id
  display_name   = "public"

  route_rules {
    destination       = "0.0.0.0/0"
    network_entity_id = oci_core_internet_gateway.pulse.id
  }
}

# The Kubernetes API (6443) is deliberately not open: reach it through an SSH tunnel.
resource "oci_core_security_list" "public" {
  compartment_id = var.compartment_ocid
  vcn_id         = oci_core_vcn.pulse.id
  display_name   = "public"

  egress_security_rules {
    destination = "0.0.0.0/0"
    protocol    = "all"
  }

  dynamic "ingress_security_rules" {
    for_each = { 80 = "0.0.0.0/0", 443 = "0.0.0.0/0", 22 = var.admin_cidr }
    content {
      protocol = "6" # TCP
      source   = ingress_security_rules.value
      tcp_options {
        min = ingress_security_rules.key
        max = ingress_security_rules.key
      }
    }
  }

  ingress_security_rules {
    protocol = "1" # ICMP "fragmentation needed": path MTU discovery breaks without it
    source   = "0.0.0.0/0"
    icmp_options {
      type = 3
      code = 4
    }
  }
}

resource "oci_core_subnet" "public" {
  compartment_id    = var.compartment_ocid
  vcn_id            = oci_core_vcn.pulse.id
  display_name      = "public"
  cidr_block        = "10.0.1.0/24"
  dns_label         = "public"
  route_table_id    = oci_core_route_table.public.id
  security_list_ids = [oci_core_security_list.public.id]
}
