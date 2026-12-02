# ADR-0016: Application memory budget of 3 GiB from v4

## Status
Accepted

## Date
2026-11-30

## Context
[ADR-0015](0015-memory-budget-without-swap.md) split 2,048 MiB among the five application containers with margins of 3 to
5% over the measured peaks, and noted that media-service had no traffic in that measurement. Step 3 of
[ADR-0014](0014-media-service.md) (moderation-service downloads photos from media-service over gRPC) gave it traffic. In
the benchmark, where swap is off, media-service was killed by the OOM killer at 272 MiB three times, once while idle after
the load.

Native Memory Tracking of media-service (limit temporarily 512 MiB, end of a smoke run) showed anonymous memory of 277 MiB.
NMT committed 258 MiB: heap 80, metaspace 77 and class space 13, symbols 28, code cache 30, CDS 12, threads 7 (66 threads),
NMT itself 5, other, internal and arena 7; about 19 MiB more was untracked (malloc). The live heap after a full GC was about
32 MiB. So the part outside the heap was about 175 to 185 MiB. It is not a leak, and Micrometer's "nonheap" does not
include symbols, CDS or threads, which is why the metrics did not show it.

Lowering the heap did not help: the committed heap stayed at 76 MiB with `-Xmx128m` and with `-Xmx80m` alike; what grew was
JIT-compiled code and metaspace (107 to 127 MiB), plus malloc. With `-Xmx64m` and `-XX:TieredStopAtLevel=1` (C1 only)
media-service fit: peak 222 to 229 MiB, flat at 229 to 230 MiB for 10 minutes idle, 231 MiB with 9 MB photos.

But a 9 MB photo (uploads are allowed up to 10 MB; the benchmark only uses a small sample image) killed moderation-service
(400 MiB) on the first photo and the monolith (632 MiB) on the fourth. The monolith's case predates step 3: on main
`624bf6f` it reached 704 MiB.

The need was measured as in ADR-0015: every application container at 1 GiB, swap off, heaps unchanged, media-service with
default JIT and `-Xmx128m`, the branch with step 3 (commit `07390d2`), one normal run, one stress run, then nine 9 MB
photos (five one after another, four at once). Raw data is not kept in the repository. Peak anonymous memory, MiB:

| run | monolith | api-gateway | moderation-service | notification-service | media-service | sum |
|---|---:|---:|---:|---:|---:|---:|
| step 3, normal | 502 | 271 | 386 | 373 | 277 | 1,809 |
| step 3, stress | 626 | 361 | 391 | 367 | 278 | 2,023 |
| step 3, stress then 9 MB photos | 726 | 361 | 425 | 364 | 317 | 2,202 |
| main `624bf6f`, smoke then 9 MB photos | 704 | 260 | 390 | 345 | 258 | 1,957 |

No OOM kills, all nine photos were published, and stress mixed p95 was 716 ms (ADR-0015 measured 778). Step 3 raises
moderation-service's base by about 30 MiB (361 to 391; gRPC, Netty, Resilience4j), and a 9 MB photo adds about 30 MiB in
both.

ADR-0015's own stress peaks already summed to 1,965 of 2,048 MiB, and v5 (identity and core, see the version plan) adds a
sixth JVM. Every Spring JVM here carries about 175 to 185 MiB outside its heap.

## Decision
From v4 on the application gets 4 CPUs and 3 GiB (3,072 MiB) in total. v4's limits are the peak of the table above plus
about 10%:

| service | CPUs | `mem_limit` = `memswap_limit` | `JAVA_TOOL_OPTIONS` |
|---|---:|---:|---|
| monolith | 2.0 | 800 MiB | `-Xmx240m` |
| api-gateway | 0.75 | 400 MiB | `-Xmx144m` |
| moderation-service | 0.25 | 470 MiB | `-Xmx112m` |
| notification-service | 0.5 | 410 MiB | `-Xmx128m` |
| media-service | 0.5 | 352 MiB | `-Xmx128m` |

800 + 400 + 470 + 410 + 352 = 2,432 MiB. CPUs, heaps and `MALLOC_ARENA_MAX=2` are unchanged from ADR-0015. The remaining
640 MiB are not handed out: they are room for v5's sixth service, which will split the 3 GiB again. Swap stays off, and
media-service keeps the default JIT (no C1-only flag).

The limit does not change the speed numbers: the heap is a fixed `-Xmx`, so a container limit above the peak only decides
whether the service is killed, not how fast it runs.

## Alternatives considered
- **Keep 2 GiB and squeeze (C1 only and smaller heaps)** - rejected: it works for media-service, but the monolith and
  moderation-service still do not hold a 10 MB photo, and doing the same to every service would make the comparison between
  versions measure JVM flags instead of the architecture.
- **2.5 GiB** - rejected: v4 needs 2,432 MiB, which leaves nothing for v5.
- **1 GiB per service, as in the measurement** - rejected for the reason ADR-0015 gave: it hides what a service needs.

## Consequences
- v0 to v3 ran with 2 GiB of RAM plus as much swap (ADR-0015), so their memory numbers were not comparable with v4's
  already. This change itself does not move latency, because the heaps are fixed; comparing v4's latency with v3's keeps
  the caveat of ADR-0015 (its JVM settings moved the stress numbers).
- The margins are about 10%, so a 10 MB photo is inside the budget. The benchmark still uses its small sample image; the
  9 MB check is manual.
- The development `docker-compose.yml` gives media-service the same 352 MiB.

## Addendum: step 5, media-service takes the uploads (2026-12-02)
With step 5 of [ADR-0014](0014-media-service.md) the browser uploads photos to media-service, and 352 MiB no longer held:
the benchmark's smoke run peaked at 357 MiB, and a 9 MB photo after a smoke run was killed by the OOM killer. Measured as
above (limit temporarily 1 GiB, swap off, heap unchanged), two causes came out, and both were fixed before sizing:

- **No limit on concurrent uploads.** Each one holds its file, the storage client's part buffers and a thumbnail decode in
  the heap; nine simultaneous 9 MB uploads ran the 128 MiB heap out. media-service now runs at most 3 at a time (ADR-0014,
  step 5 as built).
- **A photo-sized direct buffer kept per thread.** Reading the uploaded file into a `byte[]` goes through a temporary
  direct buffer as large as the file (`sun.nio.ch.Util.getTemporaryDirectBuffer`), and the JDK caches one per thread
  without shrinking it. Every Tomcat thread that once took a 9 MB upload kept 9 MB of direct memory, idle anonymous memory
  climbed from 331 to 469 MiB, and after about thirteen threads the 128 MiB direct limit was full
  (`Cannot reserve 9114148 bytes of direct buffer memory`). The upload limit cannot stop it, because the uploads land on
  different threads. `-Djdk.nio.maxCachedBufferSize=262144` stops the JDK from keeping buffers above 256 KiB.

With both fixed, measured in the order above (the smoke run first, then the 9 MB photos, anonymous memory read four times a
second from the end of the smoke run on): 335 MiB after the smoke run, 389 MiB after nine sequential 9 MB uploads, 394 to
395 MiB over three rounds of nine simultaneous ones (flat between rounds; six to eight accepted and the rest answered 503
busy per round) and over 18 sequential ones; no OutOfMemoryError. A first try at 400 MiB (that peak plus 10%, but measured
on a freshly started container) was killed by the OOM killer on the first 9 MB photo right after a smoke run, so the
sampling misses short peaks (three photo-sized direct buffers at once, heap growth) and the cgroup also counts memory the
kernel cannot take back. The limit is the peak plus about 16%:

| service | CPUs | `mem_limit` = `memswap_limit` | `JAVA_TOOL_OPTIONS` |
|---|---:|---:|---|
| media-service | 0.5 | 460 MiB | `-Xmx128m -Djdk.nio.maxCachedBufferSize=262144` |

800 + 400 + 470 + 410 + 460 = 2,540 MiB; 532 MiB stay free for v5. The other services are unchanged. The monolith's old
multipart upload, which step 6 removes, reads files the same way; its OOM with a 9 MB photo (above) was not checked for this
cause.
