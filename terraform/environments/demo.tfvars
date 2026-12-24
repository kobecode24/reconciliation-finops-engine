# For one afternoon: apply, look at it, destroy
environment = "demo"
disposable  = true

nat_gateway_per_zone = false
flow_logs            = false

# 3 machines with 2 processors and 8 GB. As SPOT they would save about half a dollar in 3 hours,
# but a machine that AWS takes back would spoil the demonstration
node_instance_types = ["m6a.large"]
nodes_per_zone      = { min = 1, max = 2, desired = 1 }

cluster_log_types  = ["audit"]
log_retention_days = 1
