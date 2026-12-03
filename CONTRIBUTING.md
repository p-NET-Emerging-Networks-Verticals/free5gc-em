# Contributing

See the [README](README.md) for what the app does, how to build and test it, and how releases work.

## Layout

```
src/main/resources/static/openapi/   The TEP spec (tep-api.openapi.yaml) and the 3GPP files; the server is generated
                                     from here, and Swagger UI serves the same files
src/main/java/gr/pnet/em/
  tep/<resource>/                    One TEP resource: its delegate (implements the generated *ApiDelegate), service and
                                     Mongo document or free5GC mapping
  nef/qossession/                    The 3GPP AsSessionWithQoS delegates, which answer 501 on free5GC
  nrf/                               This app at the free5GC NRF (registration, heartbeat, discovery, OAuth2 tokens),
                                     and the calls to the AMF and SMF
  error/                             RFC 9457 problem details for every error
  web/                               The x-correlator and the access log
  support/                           Paging, the natural-id Mongo store, Location headers, outbound call logging
charts/free5gc-em/                   Helm chart
```

Generated code lives in `gr.pnet.em.generated.tep` (the server) under `target/generated-sources`, and is excluded from coverage.

## Conventions

- **Commits:** [Conventional Commits](https://www.conventionalcommits.org/) (`feat:`, `fix:`, `build:`, `ci:`, `test:`, `docs:`, `chore:`). Scope by area, e.g. `feat(tep): …`, `fix(nrf): …`, `build(chart): …`.
- **Branching:** trunk-based on `main`, with short-lived feature branches and pull requests.
- **Versioning:** SemVer. Releases come only from `vX.Y.Z` tags, and each gets a GitHub Release with generated notes; between releases, `main` builds `1.0.0-SNAPSHOT`.
- **Errors:** throw the exceptions in `gr.pnet.em.error`; never build error responses by hand. Pass the JSON pointer of the offending field to `InvalidRequestException` when there is one.
- **free5GC data:** the collections free5GC's webconsole owns (`subscriptionData.*`, `policyData.ues.*`) are read and written as raw `org.bson.Document` through the driver's collections, and only TEP's fields are set, so nothing the webconsole stores is lost. A write that spans collections is ordered so the same request again repairs an interrupted one (see `SubscriberService`).
- **What free5GC can't do:** answer 501 with a `NotImplementedException` whose message says why, and explain it in the README's "What answers 501, and why".

## Adding a TEP operation

1. Add it to [tep-api.openapi.yaml](src/main/resources/static/openapi/tep-api.openapi.yaml), and bump `info.version`.
2. `./mvnw generate-sources`, then implement the new method of the generated `*ApiDelegate` in the resource's delegate. A delegate method the app doesn't implement answers 501.
3. Add web tests (`gr.pnet.em.web`) for its statuses, and an integration test if it touches Mongo or free5GC.
4. Sync the spec (below).

## Syncing the TEP spec

The contract is [tep-openapi](https://github.com/p-NET-Emerging-Networks-Verticals/tep-openapi): `tep-api.openapi.yaml` and `TS29122_AsSessionWithQoS_Bundle.openapi.yaml`, the self-contained 3GPP spec it references. This repo and camara-tep keep identical copies of both, under the same names, so a change to the spec is copied to all three:

1. **`tep-openapi`**: the two files at the repository root.
2. **This repo**: `src/main/resources/static/openapi/`.
3. **camara-tep `libs/tep-client`**: `src/main/openapi/`. If the change adds 3GPP API classes a service needs, wire them as beans in `TepClientConfig`, as `SubscriberManagementApi` and `QualityProfileApi` are.

The two files must sit side by side: the spec references the bundle by a relative path, and the bundle references itself by its own name.

Keep the spec at OpenAPI 3.0.x while it references the 3GPP files: in a 3.1 document the generators inline external references, and the 3GPP models get names like `FetchAllASSessionWithQoSSubscriptions200ResponseInner`.
