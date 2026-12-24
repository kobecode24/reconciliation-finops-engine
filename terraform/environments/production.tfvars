environment = "production"
disposable  = false

nat_gateway_per_zone = true
flow_logs            = true

node_instance_types = ["m6a.xlarge"]
nodes_per_zone      = { min = 1, max = 3, desired = 1 }
node_disk_gb        = 100

cluster_log_types  = ["api", "audit", "authenticator"]
log_retention_days = 365
