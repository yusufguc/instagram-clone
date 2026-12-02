### v4-outage (full, 1 runs, commit 0db09ab)

| metric | median | run 1 |
|---|---:|---:|
| mixed latency p50 (ms) | **3** | 3 |
| mixed latency p95 (ms) | **17** | 17 |
| mixed latency p99 (ms) | **284** | 284 |
| mixed error rate | **0.00%** | 0.00% |
| mixed requests | **17426** | 17426 |
| total requests (all scenarios) | **22193** | 22193 |
| 429 responses (rate limit; all scenarios) | **0** | 0 |
| upload_to_published p50 (ms) | **836** | 836 |
| upload_to_published p95 (ms) | **1242** | 1242 |
| upload_to_published p99 (ms) | **1861** | 1861 |
| upload timeouts | **103** | 103 |
| like_to_notification p50 (ms) | **414** | 414 |
| like_to_notification p95 (ms) | **642** | 642 |
| like_to_notification p99 (ms) | **653** | 653 |
| notification timeouts | **0** | 0 |
| max memory, all containers summed (MiB) | **2701** | 2701 |
| max memory, application containers summed (MiB; budget 2048 up to v3, 3072 from v4) | **1893** | 1893 |
| max CPU, application containers summed (% of one core; budget 400) | **185** | 185 |
| max outbox unsent events (monolith) | **24** | 24 |
| max outbox unsent events (moderation-service) | **3** | 3 |
| max posts pending moderation | **60** | 60 |
| max Hikari pending connections | **0** | 0 |
| max JVM heap used (MiB, monolith) | **102** | 102 |
| max JVM heap used (MiB, moderation-service) | **79** | 79 |
| max JVM heap used (MiB, notification-service) | **65** | 65 |
| max process CPU usage (fraction of all Docker VM CPUs, notification-service) | **0.780** | 0.780 |
| max memory (MiB): instaklon-api-gateway | **274.6** | 274.6 |
| max memory (MiB): instaklon-app | **522.9** | 522.9 |
| max memory (MiB): instaklon-garage | **4.6** | 4.6 |
| max memory (MiB): instaklon-grafana | **67.8** | 67.8 |
| max memory (MiB): instaklon-kafka | **420.8** | 420.8 |
| max memory (MiB): instaklon-media-service | **343.9** | 343.9 |
| max memory (MiB): instaklon-moderation-service | **393.4** | 393.4 |
| max memory (MiB): instaklon-notification-service | **363.1** | 363.1 |
| max memory (MiB): instaklon-nsfw-model | **107.8** | 107.8 |
| max memory (MiB): instaklon-postgres | **134.6** | 134.6 |
| max memory (MiB): instaklon-prometheus | **106.3** | 106.3 |
| max memory (MiB): instaklon-redis | **10.6** | 10.6 |
| max CPU (% of one core): instaklon-api-gateway | **53** | 53 |
| max CPU (% of one core): instaklon-app | **116** | 116 |
| max CPU (% of one core): instaklon-garage | **10** | 10 |
| max CPU (% of one core): instaklon-grafana | **1** | 1 |
| max CPU (% of one core): instaklon-kafka | **9** | 9 |
| max CPU (% of one core): instaklon-media-service | **53** | 53 |
| max CPU (% of one core): instaklon-moderation-service | **17** | 17 |
| max CPU (% of one core): instaklon-notification-service | **49** | 49 |
| max CPU (% of one core): instaklon-nsfw-model | **200** | 200 |
| max CPU (% of one core): instaklon-postgres | **16** | 16 |
| max CPU (% of one core): instaklon-prometheus | **1** | 1 |
| max CPU (% of one core): instaklon-redis | **2** | 2 |

Latency numbers are the `mixed` scenario only (the pipelines' polling is excluded). Memory is the container-reported use (`docker stats`), sampled about every 5 s.
All k6 thresholds passed in every run.
