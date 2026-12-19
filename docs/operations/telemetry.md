# Telemetry
Keep /metrics private. Use a separate random METRICS_TOKEN of 32 or more characters. Supply the same token through the Prometheus credentials file. Attach a reviewed OpenTelemetry Java agent via JAVA_TOOL_OPTIONS=-javaagent:/opt/otel.jar and configure OTEL_EXPORTER_OTLP_ENDPOINT and OTEL_SERVICE_NAME. Without an SDK or agent spans are inactive. Disable URL query capture and review agent redaction before enabling OIDC traffic.

On PlatformDown check scrape authorization, host allowlist and /health. Compare /ready and circuit gauges. A negative backlog means the database query failed. For queue alerts check expired leases and worker errors by job ID. Never clear fencing counters. For elevated 503s inspect Redis availability and admission pressure before changing budgets.
