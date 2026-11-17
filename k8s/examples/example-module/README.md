# Example module on Kubernetes

Deploys the demo plugin `olympus/example-module` (port 8090) next to the platform.

```bash
kubectl apply -k k8s/examples/example-module -n olympus-dev
kubectl -n olympus-dev rollout status deploy/example-module
```

Then register it in the admin UI (**Modules → Add module**) with:

| Field | Value |
|---|---|
| Base URL | `http://example-module:8090` (Service DNS name — same namespace as the gateway/registry) |
| Import manifest | on (read from `http://example-module:8090/.well-known/module-manifest`) |

The registry fetches the manifest and health-checks the module; the gateway picks up the route within
`OLYMPUS_ROUTES_REFRESH` and exposes it at `/api/modules/example/**`.

If the module lives in another namespace use the FQDN (`http://example-module.<ns>.svc.cluster.local:8090`)
and allow it in that namespace's NetworkPolicies.

Use another registry/tag with `kustomize edit set image olympus/example-module=<registry>/example-module:<tag>`
(run inside this directory) or a small overlay.
