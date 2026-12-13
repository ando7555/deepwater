---
name: kubernetes
description: Decide whether Kubernetes is needed yet and, when it is, plan a safe move of a containerised Spring Boot + React app - readiness checklist, minimal manifests (Deployment, Service, Ingress, ConfigMap, Secret, probes, resources, HPA), managed vs self-hosted, and the operational cost. Use when the user mentions Kubernetes, K8s, Helm, scaling, "should we move off Railway/Heroku/PaaS", or production operations at larger scale. Advisory: does not create cluster resources.
argument-hint: "<question, or the service to plan for>"
skills:
  - mentor
  - design-principles
---

# Kubernetes (future, optional)

Question: $ARGUMENTS

First find out how the application runs today (deploy docs, `ARCHITECTURE.md`). If it runs on a
platform as a service and the platform meets today's needs, the honest default answer is **not
yet**. Kubernetes trades a monthly platform bill for engineering time: clusters, upgrades,
networking, certificates, secrets, monitoring and on-call. Say that clearly before any manifest.

## When it becomes worth it (look for at least two, with evidence)

- Several services with different scaling profiles, and the platform's limits are measured, not guessed.
- Cost: measured platform spend clearly above what a managed cluster plus the team's time costs.
- Compliance or data-residency rules the platform cannot meet.
- A team (or contractor) able to operate it, with on-call.
- Needs the platform lacks: GPUs for self-hosted models, private networking, custom sidecars.

If not, improve what exists first: health checks, autoscaling on the platform, a second region or
replica, backups, monitoring. Record the decision in an ADR either way.

## Readiness checklist before any move

- [ ] Images are stateless, run as non-root, configured only by env vars (see `docker`).
- [ ] Liveness and readiness endpoints exist and behave correctly.
- [ ] Graceful shutdown; no work lost on SIGTERM (outbox or idempotent jobs).
- [ ] Scheduled jobs are safe with more than one replica (lock or leader election).
- [ ] Sessions/tokens do not depend on in-memory state of one instance.
- [ ] Database is managed outside the cluster, with backups and tested restore.
- [ ] Logs to stdout, metrics exposed, request ids propagate.
- [ ] Secrets in a secret manager, not in Git.

## Minimal shape (per service)

| Resource | Purpose | Key settings |
| --- | --- | --- |
| Deployment | Runs N replicas | image by digest, `resources.requests/limits`, `readinessProbe`, `livenessProbe`, `startupProbe` for slow JVM start, `securityContext.runAsNonRoot` |
| Service | Stable in-cluster address | ClusterIP |
| Ingress / Gateway API | HTTPS from outside | TLS via cert-manager; SSE needs long timeouts and no buffering |
| ConfigMap / Secret | Configuration | Secrets from an external manager (External Secrets, cloud KMS) |
| HorizontalPodAutoscaler | Scale on CPU or custom metric | min 2 for availability |
| PodDisruptionBudget | Keep capacity during upgrades | `minAvailable: 1` |

Use a managed cluster (EKS, GKE, AKS, or a smaller provider) rather than running the control
plane. Start with plain manifests or Kustomize; add Helm when there are several environments to
template. GitOps (Argo CD / Flux) once more than one person deploys.

## Output

Answer the question with: current state (verified), the decision criteria above filled with
evidence, a recommendation (often "not yet, do X first"), and, only if the move is justified, a
staged migration plan (one service, staging first, rollback path). Never apply resources to a real
cluster without the owner's explicit word.
