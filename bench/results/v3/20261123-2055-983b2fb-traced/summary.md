### v3 (full, 1 runs, commit 983b2fb)

| metric | median | run 1 |
|---|---:|---:|
| mixed latency p50 (ms) | **4** | 4 |
| mixed latency p95 (ms) | **21** | 21 |
| mixed latency p99 (ms) | **118** | 118 |
| mixed error rate | **0.00%** | 0.00% |
| mixed requests | **17456** | 17456 |
| total requests (all scenarios) | **23019** | 23019 |
| 429 responses (rate limit; all scenarios) | **0** | 0 |
| upload_to_published p50 (ms) | **667** | 667 |
| upload_to_published p95 (ms) | **1243** | 1243 |
| upload_to_published p99 (ms) | **1456** | 1456 |
| upload timeouts | **0** | 0 |
| like_to_notification p50 (ms) | **426** | 426 |
| like_to_notification p95 (ms) | **658** | 658 |
| like_to_notification p99 (ms) | **2411** | 2411 |
| notification timeouts | **0** | 0 |
| max memory, all containers summed (MiB) | **3133** | 3133 |
| max memory, application containers summed (MiB; budget 2048) | **1822** | 1822 |
| max CPU, application containers summed (% of one core; budget 400) | **191** | 191 |
| max outbox unsent events (monolith) | **89** | 89 |
| max outbox unsent events (moderation-service) | **4** | 4 |
| max posts pending moderation | **95** | 95 |
| max Hikari pending connections | **0** | 0 |
| max JVM heap used (MiB, monolith) | **130** | 130 |
| max JVM heap used (MiB, moderation-service) | **84** | 84 |
| max JVM heap used (MiB, notification-service) | **78** | 78 |
| max process CPU usage (fraction of all Docker VM CPUs, notification-service) | **0.867** | 0.867 |
| max memory (MiB): instaklon-api-gateway | **362.2** | 362.2 |
| max memory (MiB): instaklon-app | **694** | 694 |
| max memory (MiB): instaklon-garage | **4.7** | 4.7 |
| max memory (MiB): instaklon-grafana | **75.9** | 75.9 |
| max memory (MiB): instaklon-jaeger | **512** | 512 |
| max memory (MiB): instaklon-kafka | **422.4** | 422.4 |
| max memory (MiB): instaklon-moderation-service | **511.9** | 511.9 |
| max memory (MiB): instaklon-notification-service | **256** | 256 |
| max memory (MiB): instaklon-nsfw-model | **101.9** | 101.9 |
| max memory (MiB): instaklon-postgres | **140.8** | 140.8 |
| max memory (MiB): instaklon-prometheus | **54.4** | 54.4 |
| max memory (MiB): instaklon-redis | **10.6** | 10.6 |
| max CPU (% of one core): instaklon-api-gateway | **65** | 65 |
| max CPU (% of one core): instaklon-app | **112** | 112 |
| max CPU (% of one core): instaklon-garage | **8** | 8 |
| max CPU (% of one core): instaklon-grafana | **7** | 7 |
| max CPU (% of one core): instaklon-jaeger | **41** | 41 |
| max CPU (% of one core): instaklon-kafka | **18** | 18 |
| max CPU (% of one core): instaklon-moderation-service | **15** | 15 |
| max CPU (% of one core): instaklon-notification-service | **40** | 40 |
| max CPU (% of one core): instaklon-nsfw-model | **220** | 220 |
| max CPU (% of one core): instaklon-postgres | **19** | 19 |
| max CPU (% of one core): instaklon-prometheus | **0** | 0 |
| max CPU (% of one core): instaklon-redis | **7** | 7 |

Latency numbers are the `mixed` scenario only (the pipelines' polling is excluded). Memory is the container-reported use (`docker stats`), sampled about every 5 s.
All k6 thresholds passed in every run.
