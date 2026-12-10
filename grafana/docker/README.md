# Grafana observability stack

This Docker Compose bundle runs Grafana, Prometheus, Loki, and Tempo on one Linux Docker host. Alloy collects opted-in container logs. Grafana provisions all three data sources and is the only Traefik router. Prometheus scrapes IPv4 addresses on the shared `metrics` network, and applications send traces to Tempo over that network.

## Deploy with Compose

1. Point `grafana.microfalx.net` at Traefik, or set `GRAFANA_HOST` in a local `.env` file. The router uses your existing `websecure` entrypoint, `le` resolver, and external `proxy` network.
2. If the shared `metrics` network does not yet exist, create it on the Docker host.

   ```sh
   docker network create --driver bridge --internal metrics
   ```

   In the Heimdall Compose project, keep `metrics` in the service's network list and change its top-level definition to:

   ```yaml
   networks:
     metrics:
       external: true
   ```

   Keep the existing `proxy` and `db` definitions. Recreate the affected app containers so their new network membership and labels take effect. If you prefer to reuse the current project-scoped network, find its actual name with `docker network ls`, set `networks.metrics.name` in this bundle's Compose file, and use the same actual name in the network relabel rule in `prometheus.yaml`.

3. From the unpacked directory, generate the initial Grafana admin password and start the stack. The secret file is readable by the Grafana container user. The host directory restricts access by other local users.

   ```sh
   mkdir -m 700 secrets
   (umask 077 && openssl rand -hex 32 > secrets/grafana_admin_password.txt)
   chmod 0444 secrets/grafana_admin_password.txt
   docker compose config --quiet
   docker compose up -d
   docker compose ps
   ```

4. Open Grafana and sign in as `admin` with the generated password. Grafana applies this file on initial database creation. For an existing Grafana volume, manage the password through Grafana.

## Exporter configuration

Prometheus scrapes Node Exporter and MySQL Exporter over the private `observability` network. Node Exporter reads the Docker host filesystem through a read-only mount. Its network metrics describe the container's network namespace.

Set `NODE_EXPORTER_NODENAME=argus-prod-01` in the Compose `.env` file to set the `nodename` label on `node_uname_info`. The default is `node-exporter`. Apply the change with `docker compose up -d node-exporter`. In Grafana, use the `nodename` label from `node_uname_info{job="node-exporter"}` for the display name. Dashboards that display the Prometheus `instance` label use the scrape target address.

### Name the MySQL target

Set `MYSQL_EXPORTER_INSTANCE=argus-mysql` in the Compose `.env` file to name the MySQL target in dashboards that use the Prometheus `instance` label. The default is `mysql-exporter:9104`. When upgrading from the static MySQL scrape configuration, run `docker compose restart prometheus` once to load the Docker discovery job. Apply the name with `docker compose up -d mysql-exporter`. Prometheus picks it up on the next Docker discovery refresh. Changing the label starts new time series under the new name.

### Create the MySQL monitoring account

MySQL Exporter defaults to `mysql:3306`, with user `prometheus` and an empty password. The MySQL container must join the same external Docker network named `db` and be reachable there as `mysql`. Use the port MySQL listens on inside its container. For a Docker port mapping of `9906:3306`, the exporter connects to `mysql:3306`. [Docker Compose networking](https://docs.docker.com/compose/how-tos/networking/)

Run the following as a MySQL administrator. Replace `XXX` with your password and replace the example network and netmask in both statements with the exporter source subnet as seen by MySQL. For a MySQL container on the shared network, find its subnet with `docker network inspect db`.

```sql
CREATE USER 'prometheus'@'172.20.0.0/255.255.255.0' IDENTIFIED BY 'XXX' WITH MAX_USER_CONNECTIONS 3;
GRANT PROCESS, REPLICATION CLIENT, SELECT ON *.* TO 'prometheus'@'172.20.0.0/255.255.255.0';
```

The exporter uses direct grants. `PROCESS` allows server-wide thread inspection, `REPLICATION CLIENT` allows replication status queries, and `SELECT` lets collectors read statistics and metadata. The upstream grant includes read access to application tables, so keep the account scoped to the exporter source subnet. [MySQL Exporter grants](https://github.com/prometheus/mysqld_exporter/blob/v0.17.2/README.md#required-grants)

Set `MYSQL_EXPORTER_PASSWORD='XXX'` in the Compose `.env` file using the same password. Set `MYSQL_EXPORTER_ADDRESS` or `MYSQL_EXPORTER_USER` there if you use a different address or account. Apply the settings with `docker compose up -d mysql-exporter` and check `mysql_up{job="mysql-exporter"}` in Grafana Explore using Prometheus. A value of `1` confirms the exporter can connect to MySQL.

If the connection fails, check that both containers appear in `docker network inspect db`. Run `docker run --rm --network db busybox nc -z -w 3 mysql 3306` to test DNS and the MySQL TCP port from that network. Check `docker compose logs --tail=50 mysql-exporter` after a scrape. An unknown hostname points to the network or service alias, a refused TCP connection points to the listener or port, and a MySQL access-denied error points to the credentials or account host restriction.

If MySQL returns error 1524 (`Plugin 'mysql_native_password' is not loaded`), look up the exact account host as a MySQL administrator and migrate the exporter account to `caching_sha2_password`. MySQL 8.4 disables the old plugin by default, and MySQL 9.0 removes it. [MySQL native authentication](https://dev.mysql.com/doc/refman/8.4/en/native-pluggable-authentication.html)

```sql
SELECT User, Host, plugin FROM mysql.user WHERE User = 'prometheus';
ALTER USER 'prometheus'@'172.20.0.0/255.255.255.0'
  IDENTIFIED WITH caching_sha2_password BY 'XXX';
```

Replace the example host with the affected account's exact `Host` value and use the password configured in `MYSQL_EXPORTER_PASSWORD`, or update both together. The existing grants carry over. Confirm the next scrape reports `mysql_up=1`.

### Enable detailed MySQL metrics

The default collectors cover the server status and variables used by overview dashboards. For a starting point, import the community MySQL Overview dashboard (ID `7362`) and select the Prometheus data source. Replication panels populate on servers with replication configured. [MySQL Overview dashboard](https://grafana.com/grafana/dashboards/7362-mysql-overview/)

For query digest, file I/O, and per-table I/O panels, check `SHOW VARIABLES LIKE 'performance_schema';`. Performance Schema is on by default in MySQL 8.x. If it is off, add `performance_schema=ON` under `[mysqld]` in the server configuration and restart MySQL. For query digest metrics, ensure the `statements_digest` consumer is enabled in `performance_schema.setup_consumers` and that statement instruments are enabled and timed in `performance_schema.setup_instruments`. MySQL 8.x enables these by default. [Performance Schema startup configuration](https://dev.mysql.com/doc/refman/8.4/en/performance-schema-startup-configuration.html) · [Statement instrumentation](https://dev.mysql.com/doc/refman/8.4/en/performance-schema-statement-tables.html)

Add the collector flags for the panels you use to the existing `mysql-exporter.command` list in `compose.yaml`, then run `docker compose up -d mysql-exporter` again. Statement and per-table collectors can increase the number of Prometheus time series. [MySQL Exporter collector reference](https://github.com/prometheus/mysqld_exporter/blob/v0.17.2/README.md#collector-flags)

| Metrics | Exporter flag |
| --- | --- |
| Query counts and latency by statement digest | `--collect.perf_schema.eventsstatements` |
| File I/O by instrument | `--collect.perf_schema.file_events` |
| I/O latency by table | `--collect.perf_schema.tableiowaits` |

For file or table I/O panels, also check that the relevant `wait/io/file/%` or `wait/io/table/sql/handler` instruments are enabled and timed in `performance_schema.setup_instruments`. These metrics accumulate as MySQL handles workload. [Performance Schema instrument configuration](https://dev.mysql.com/doc/refman/8.4/en/performance-schema-quick-start.html)

## Opt in from an application

Add these under the app's existing service-level `labels` list for Docker Compose:

```yaml
- "prometheus.scrape=true"
- "prometheus.port=8080"
- "prometheus.path=/actuator/prometheus"
- "loki.collect=true"
```

The path is an example for an app with a Prometheus-enabled Spring Boot Actuator endpoint. Confirm Heimdall's actual metrics path and listener. The port is the internal container port. Omit the path label to use `/metrics`. Use `prometheus.scheme=https` only when the metrics listener itself serves HTTPS, with a certificate trusted by Prometheus and valid for the scrape address. For endpoints requiring credentials or custom TLS settings, add a separate scrape job in `prometheus.yaml`.

Set an OpenTelemetry service name and configure your tracing SDK or agent to export OTLP. For an SDK that supports the signal-specific OTLP HTTP variables:

```yaml
environment:
  OTEL_SERVICE_NAME: heimdall
  OTEL_EXPORTER_OTLP_TRACES_PROTOCOL: http/protobuf
  OTEL_EXPORTER_OTLP_TRACES_ENDPOINT: http://tempo:4318/v1/traces
```

OTLP gRPC is also available at `tempo:4317`. Alloy pulls logs from the Docker API, so the application's logging driver must support `docker logs`.

In Grafana Explore, run `up{job="docker"}` in Prometheus and `{service_name="heimdall"}` in Loki. In Tempo, search for a trace after the app has sent some traffic. For troubleshooting use `docker compose logs prometheus alloy loki tempo`.

The stack uses node-local named volumes with 15 days of metric retention and 7 days each for logs and traces. The shared metrics network is a trust boundary. Its members can reach Tempo's ingest and query ports and the Prometheus HTTP endpoint. The Docker API proxy is on a separate internal network. Its allowed read endpoints can return container metadata, environment values, and logs.

## Move to Swarm

This Compose file is for Docker Engine. Use these changes when preparing a Swarm stack file:

- Create shared external overlay networks named `proxy` and `metrics` when you cut over. Attach Traefik to `proxy` and the application services to `metrics`. Configure Traefik v3's Swarm provider, move Grafana's routing labels to `deploy.labels`, and change `traefik.docker.network` to `traefik.swarm.network`. The router, resolver, and Grafana port labels remain the same. [Traefik Swarm routing](https://doc.traefik.io/traefik/routing/providers/swarm/)
- Mount `prometheus.swarm.yaml` as the Prometheus config. It scrapes each replicated task directly. Move the `prometheus.*` labels to the application services' `deploy.labels`. Schedule the Docker API proxy on a manager, keep it on the private API network, and add `SERVICES: "1"`, `TASKS: "1"`, and `NODES: "1"` to its environment. [Prometheus Swarm discovery](https://prometheus.io/docs/guides/dockerswarm/)
- Remove the top-level Compose `name`, set restart behavior using `deploy.restart_policy`, and use Swarm configs for the mounted configuration files, or put those files at the same absolute paths on the nodes that run each service. Use a Swarm secret for Grafana's admin password.
- Pin each stateful service to its data node with a placement constraint, or configure storage that travels with a rescheduled task. Migrate existing volume contents before switching. Keep one replica per datastore with this local-storage configuration.
- Docker logs are node-local. For Swarm-wide logging, run Alloy and a local socket proxy on each node, or send logs to Loki through an agent already running on each node. A global Alloy service pointed at a single manager's proxy would see only that manager's local containers. Preserve the `loki.collect` opt-in at container-label level if you reuse this Alloy config, and give the agents a private route to Loki.
