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
