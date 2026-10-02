# ADR-0004: Self-hosted open-source NSFW model

## Status
Accepted

## Date
2026-10-02

## Context
Uploaded images need to be classified as SAFE / FLAGGED / REJECTED before
(or shortly after) publishing. This check could be delegated to a paid
cloud vision API or run in-house with an open-source model.

## Decision
Run an open-source pretrained NSFW image classifier in a small dedicated
service, consumed by the moderation worker (see ADR-0003). The specific
model (e.g. an existing open_nsfw-style classifier vs. a Hugging Face
image-classification model) is an implementation detail deferred to the
Docker block (Day 42-48), not an architectural decision.

## Alternatives considered
- **Cloud API** (AWS Rekognition / Google Cloud Vision SafeSearch /
  Sightengine) — rejected for this project: per-request cost for a
  non-revenue learning project, and reliance on a third-party API is
  exactly the kind of external dependency the async design in ADR-0003 is
  meant to insulate against. Self-hosting removes that dependency entirely
  and is more instructive to build end-to-end.

## Consequences
Need to containerize an actual model and define the service's API contract
(image in, `SAFE`/`FLAGGED`/`REJECTED` + confidence score out) during the
Docker block. Until then, the moderation worker talks to a STUB that always
returns `SAFE`, so the rest of the pipeline (queue, status transitions,
notifications) can be built and tested independently of the model.
