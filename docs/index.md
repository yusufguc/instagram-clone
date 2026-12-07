# Monolith to microservices, measured

One monolith split into six services, one at a time, with the same load test after every split to show what each one
cost. The code, the quick start and the architecture are in the
[repository](https://github.com/yusufguc/monolith-to-microservices).

## On this site

- [Version scorecard](versions/README.md): every version side by side, with what each step predicted.
- Step-by-step explainers, in English and Turkish:
  [v1 moderation](versions/v1-moderation-service.explainer.html),
  [v2 gateway](versions/v2-api-gateway.explainer.html),
  [v3 notification](versions/v3-notification-service.explainer.html),
  [v4 media](versions/v4-media-service.explainer.html),
  [v5 identity + core](versions/v5-identity-service.explainer.html).
- Reports: [v0](versions/v0-monolith.md), [v1](versions/v1-moderation-service.md), [v2](versions/v2-api-gateway.md),
  [v3](versions/v3-notification-service.md), [v4](versions/v4-media-service.md), [v5](versions/v5-identity-service.md).
- [Design decisions (ADRs)](https://github.com/yusufguc/monolith-to-microservices/tree/main/docs/adr)
- [Development guide](development.md): running each service, settings, the API with `curl`, metrics and tracing.
