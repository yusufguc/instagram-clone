# ADR-0015: Memory budget without swap

## Status
Accepted; the total and the limits are superseded by [ADR-0016](0016-memory-budget-3-gib.md)

## Date
2026-11-30

## Context
The benchmark gives the application under test 4 CPUs and 2 GiB in total ([ADR-0014](0014-media-service.md) divides them for
v4). While preparing v4 it turned out that the memory half of that budget had never been what it said. The compose overlay
set `mem_limit` but no `memswap_limit`, and when `memswap_limit` is missing Docker lets a container use as much swap as its
memory limit. So every "X MiB limit" in the benchmarks of v0 to v3 was in fact X MiB of RAM plus X MiB of swap.

Turning swap off (`memswap_limit` = `mem_limit`) showed what the old numbers had been hiding: media-service and
notification-service were killed by the OOM killer at 256 MiB, either while starting or under the first load. The JVM heap
was a share of the limit (`-XX:MaxRAMPercentage=75`), so the heap and everything outside it (metaspace, thread stacks,
glibc malloc arenas) competed for the same few hundred MiB.

The memory was then measured with swap off, limits of 1 GiB per service and the heap held constant, in the benchmark
(normal and stress, one run each, main at `4d7ecf0`). Raw data is not kept in the repository; the numbers are these.

| setting | total anonymous memory, normal | total anonymous memory, stress |
|---|---:|---:|
| nothing changed | 2,353 MiB | 2,670 MiB |
| `MALLOC_ARENA_MAX=2` | 1,808 MiB | 2,100 MiB |
| plus smaller heap ceilings, Tomcat at 64 threads in the monolith | 1,789 MiB | 1,965 MiB |

* glibc's malloc arenas held about 110 to 175 MiB per service. Limiting them to two cost no latency that could be seen.
* With the last setting, stress mixed p95 went from 1,219 to 778 ms, p99 from 1,537 to 919 ms, and the requests served
  from 84,403 to 94,620. No errors, no OOM kills.
* Highest anonymous memory of each service in the stress run with the last setting: monolith 603, api-gateway 355,
  moderation-service 380, notification-service 363, media-service 265 MiB.
* Live data (what the heap really holds) in the stress run: monolith about 84 to 110, api-gateway about 62,
  moderation-service about 50, notification-service about 38, media-service about 31 MiB.
* The price: api-gateway at a 144 MiB heap made 111 full collections in the stress run, 12.6 s of pauses in all.

## Decision
Swap is off for every container of the benchmark (`memswap_limit` = `mem_limit`, also for the infrastructure, whose limits
do not change). The application keeps the total of 4 CPUs / 2,048 MiB, split as the "A" budget of ADR-0014:

| service | CPUs | `mem_limit` = `memswap_limit` | `JAVA_TOOL_OPTIONS` | other |
|---|---:|---:|---|---|
| monolith | 2.0 | 632 MiB | `-Xmx240m` | Tomcat at most 64 threads |
| api-gateway | 0.75 | 368 MiB | `-Xmx144m` | |
| moderation-service | 0.25 | 400 MiB | `-Xmx112m` | |
| notification-service | 0.5 | 376 MiB | `-Xmx128m` | |
| media-service | 0.5 | 272 MiB | `-Xmx128m` | |

632 + 368 + 400 + 376 + 272 = 2,048 MiB. All five set `MALLOC_ARENA_MAX=2`. The heap is a fixed `-Xmx` and no longer a
share of the limit; `-Xmx` is always the one that wins when the Dockerfile and the environment both say something, but the
two Dockerfiles that still passed `-XX:MaxRAMPercentage=75` on the command line are changed to plain `java -jar`, so the
heap is decided in compose only. The monolith's Tomcat maximum becomes
`server.tomcat.threads.max: ${INSTAKLON_TOMCAT_THREADS_MAX:64}`: the database pool has 30 connections, so more request
threads only wait for one. The development `docker-compose.yml` gives media-service the same limits (the other services
have none there). Each limit is the measured peak of its service plus a margin.

## Alternatives considered
- **Keep swap on and keep the old limits** - rejected: the limits would not mean what they say, and a service that is
  swapping looks healthy in a memory graph while its latency suffers.
- **A bigger total than 2 GiB** - rejected: the same total in every version is what makes the versions comparable.
- **Generous limits, as in the measurement (1 GiB each)** - rejected: it would hide what a service needs.
- **Leave the heap as a percentage of the limit** - rejected: at these sizes the non-heap part is not proportional, and the
  percentage is what let the heap and the arenas fight until the OOM killer decided.

## Consequences
- The margins are narrow, 3 to 5% over the measured peak. A change that raises a service's memory by a few percent will
  be killed, not slowed, which is the point, but it will be noticed only when the benchmark is run.
- media-service has no traffic in the measurement behind this ADR: until steps 3 to 5 of ADR-0014 land it only records
  photo ownership from Kafka. Its limit (272 MiB) has to be looked at again in the v4 measurement.
- api-gateway at a 144 MiB heap pays for it in garbage collection (111 full collections, 12.6 s of pauses under stress).
  If the v4 stress run shows the gateway as the slow part, its share is the first thing to move.
- The memory numbers of v3 and earlier are not comparable with v4's: they had swap, v4 has none. Comparing "v3 used 1.9 GiB"
  with "v4 uses 1.8 GiB" would be dishonest, and the versions' reports have to say so. The latency numbers are affected too,
  and the stress one visibly (p95 1,219 to 778 ms in this measurement came from the settings above, not from code).
- The budget table in ADR-0014 ("Budget for v4") is superseded by the table above; ADR-0014 only gets a line pointing here.
