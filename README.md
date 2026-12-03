# free5gc-em

> [!NOTE]
> Part of **TEP (Telco Exposure & Programmability)**, which exposes 5G cores to applications through standard [CAMARA](https://camaraproject.org/) APIs. Start with the **[TEP documentation](https://p-net-emerging-networks-verticals.github.io/tep-architecture/)**: what TEP is, how its repositories fit together, and how to deploy it.
>
> This repository is the free5GC **element manager**: it serves the TEP API from free5GC's data and network functions. See [free5GC implementation](https://p-net-emerging-networks-verticals.github.io/tep-architecture/free5gc/) and [Element managers](https://p-net-emerging-networks-verticals.github.io/tep-architecture/element-managers/).

The free5GC side of **TEP** (Telco Exposure & Programmability): one Spring Boot app whose only northbound entrypoint is the TEP API, `/tep-api/v1`. It serves subscribers, their real-time status and location, and cells, straight from the free5GC database and network functions.

What free5GC can't support answers **501** with a problem that says why: AS sessions with QoS, quality profiles, and SIM and device swaps. See [What answers 501, and why](#what-answers-501-and-why).

It targets **free5GC v4.3.0**, and works with its later `main` too: it writes the subscriber documents in the forms both read (see [Subscribers](#subscribers)).

[camara-tep](../camara-tep) is its client: every CAMARA service there calls this app as its TEP (`TEP_BASE_URL=http://<host>:8080/tep-api/v1`).

> **Trust model.** TEP has no authentication and returns subscriber credentials (K, OPc) in plaintext. Run it behind network-level access control only; never expose it publicly.

## How it works

```
camara-tep services ── /tep-api/v1/subscriber/…, /cell/… ──▶ free5gc-em ──▶ free5GC MongoDB (the webconsole's collections)
                                                                         ──▶ NRF  (register as an AF, discovery, OAuth2 tokens)
                                                                         ──▶ AMF  (OAM: registered UEs; Namf_Location)
                                                                         ──▶ SMF  (OAM: PDU sessions)
```

| TEP path | Operations | Answered from |
|---|---|---|
| `/subscriber`, `/subscriber/{id}` | list, create, get, update, delete | the collections free5GC's webconsole writes (`subscriptionData.*`, `policyData.ues.*`) |
| `/subscriber/retrieve` | POST a device | as above, found by the device's phone number |
| `/subscriber/status` | POST a device | AMF OAM `registered-ue-context/{supi}` and SMF OAM `ue-pdu-session-info/{smContextRef}` |
| `/subscriber/location` | POST a device | AMF Namf_Location `provide-loc-info`, with the coverage area from `cells`. After v4.3.0, needs the NRF's OAuth2 off: see below. |
| `/subscriber/swaps` | POST a device | **501** |
| `/quality-profile`, `/quality-profile/{name}` | list, get | **501** |
| `/cell`, `/cell/{id}` | list, create, get, update, delete | `cells` |
| `/3gpp-as-session-with-qos/v1/{scsAsId}/subscriptions` | create, list | **501** |
| `/3gpp-as-session-with-qos/v1/{scsAsId}/subscriptions/{id}` | get, replace, change, delete | **501** |

The contract is [static/openapi/tep-api.openapi.yaml](src/main/resources/static/openapi/tep-api.openapi.yaml), **TEP 1.0.0**, a copy of [tep-openapi](https://github.com/p-NET-Emerging-Networks-Verticals/tep-openapi). Its 3GPP operations are `$ref`s into `TS29122_AsSessionWithQoS_Bundle.openapi.yaml` beside it, and the server is generated from it. Swagger UI at `/` shows it.

### Subscribers

free5GC keeps a subscriber in about a dozen documents, keyed by its `ueId` (`imsi-<IMSI>`) and most also by its serving PLMN: the credentials twice (the webconsole's copy and the UDR's), the access and mobility data (`amData`), a session management document per slice, the SMF selection data, the AM and SM policy data, slice charging data, and the identity data that maps the phone number to the `ueId`. The webconsole writes the same documents, so a subscriber made here shows in the webconsole and the other way round.

- **Id.** The subscriber id in `/subscriber/{id}` is the `_id` of its `amData` document, in hex (e.g. `6731f0c2a4b5c6d7e8f90123`): a create answers it in the `Location`, and the list and `POST /subscriber/retrieve` give it too. Updates are made in place, so it stays the same through SIM swaps and number changes. Subscribers made in the webconsole have one too. Anything other than 24 hex digits is a 400.
- **Lookups by phone number.** `retrieve`, `status`, `location` and `swaps` take a `TepDevice`, `{"phoneNumber": "..."}`, in a POST body, so phone numbers never appear in a URL. The number may have a leading `+` or not. free5GC keeps it as the GPSI `msisdn-<digits>`, digits only (its webconsole rejects anything else), so a subscriber's `phoneNumber` is answered without the `+`. Anything other than up to 15 digits is a 400 naming `/phoneNumber`.
- **Extensions.** `extensions.servingPlmnId` is the PLMN (MCC + MNC) the subscriber's data is stored under, which free5GC keys it by. It is optional on create and update (the default is `free5gc.serving-plmn-id`, `20893`), and always answered on read. Other keys are ignored.
- **Create** writes every document as the webconsole does, with its defaults: 5G-AKA with SQN `000000000023`, UE-AMBR 1 Gbps up and 2 Gbps down, and for each DNN an IPv4 session in SSC mode 1 with 5QI 9, ARP priority 8 and a session AMBR of 1000 Mbps, every slice a default one, and offline charging per slice. K and OPc must be 32 hex digits and the AMF 4, the IMSI 5 to 15 digits, a slice's `sst` 0 to 255 and its `sd`, if any, 6 hex digits (`ffffff` means none). An existing IMSI or phone number is a 409. The `amData` is written last, so an interrupted create is never listed, and creating it again completes it.
- **Update** sets only what TEP owns: IMSI, phone number, K, AMF, OPc, the serving PLMN and the data networks. Everything else stays, among it the configuration of every DNN that stays (QoS, AMBR, static address) and its flow rules, QoS flows and charging data. Data networks are matched by (sst, sd, DNN); a slice or DNN that went is dropped with its flow rules, QoS flows and charging data, and a new one gets the defaults.
  - A different `imsi` is a SIM swap: every document of the subscriber moves to the new `ueId` in place, so its id stays.
  - A different `phoneNumber` changes the GPSI and the identity data: the lookups then find the subscriber by the new number, and the old one is a 404.
  - An IMSI or phone number another subscriber has is a 409.
- **Delete** removes every document of the subscriber, its `amData` last.

Slices and DNNs are keyed the way free5GC's functions look them up: the SM policy data by the slice in hex (`01010203`: two hex digits of the SST, then the SD), as v4.3.0's UDR and PCF match it (later UDRs go by the S-NSSAI inside each entry), and a DNN's session management and SM policy data under its name with dots as `_`, as the UDR's `EscapeDnn` looks it up. The UDR reads `_` back as a dot, so a DNN is answered as the core sees it. Subscribers the webconsole made are read whichever key form it used.

free5GC's MongoDB is usually a standalone server, without transactions, so a write that spans collections is ordered for a retry to repair it: sending the same request again finishes an interrupted create, update or delete.

### Status

The UE as the core sees it now, by its SUPI (the `ueId`):

- `connectionState` comes from the AMF: `DEREGISTERED` when it has no context for the UE, otherwise `CONNECTED` or `IDLE` from its `CmState`.
- `mcc` and `mnc` are the serving network, from the UE's tracking area.
- `roaming` is whether that network isn't one of the configured home PLMNs, `tep.home-plmns` (see [Configuration](#configuration)). It is absent when no home PLMNs are configured.
- `pduSessions` are the AMF's, each with its id, DNN and slice, and its `pduAddress` from the SMF. A slice without an SD has no `sd`.
- **No `qosFlows`.** The free5GC SMF's OAM API doesn't report a session's QoS flows, so sessions have none.

### Location

The cell the AMF last has the UE in, from Namf_Location `provide-loc-info` (`req5gsLoc`): its NCGI as the cell id (PLMN `20893` and NR cell id `000000010` is cell `20893-000000010`), and `lastUpdated`, the AMF's `ueLocationTimestamp`. Once that cell is in `cells`, it also gives the cell's coverage area, `center` and `radius`. It is a 404 when the AMF has no context or no NR location for the UE.

**OAuth2.** On v4.3.0 the AMF's services allow any NF type, so the NRF gives this app, an AF, a `namf-loc` token and location works with OAuth2 on. Later free5GC lets only a GMLC or UDM use Namf_Location (`amf/internal/context/service_policy.go`), and its NRF only issues tokens for a service to the NF types the service allows: with OAuth2 on, the NRF's default, it refuses this app a `namf-loc` token (`invalid_scope`), and location answers **501** saying so. There it works with the NRF's `oauth: false`.

### Cells

- A cell is its PLMN, its NCI in nine hex digits (as 3GPP writes it), and its coverage area: a `center` (`lat`, `lon`) and a `radius` in metres, all required. Its id is the NCGI, MCC and MNC, `-`, then the NCI in lowercase: `20893-000000010`.
- Cells can be added at any time, for example when a gNB connects that wasn't planned for: the location of a UE in one of its cells gives the id to register.

### The NRF and OAuth2

The AMF and SMF check an OAuth2 access token on every service when the NRF says so, which is free5GC's default (`oauth: true` in `nrfcfg.yaml`). The NRF issues tokens only to a registered network function with a UUID v4 instance id. So this app does what free5GC's webconsole does:

- it **registers** with the NRF as an AF (`PUT /nnrf-nfm/v1/nf-instances/{id}`), in the background from startup, retrying until the NRF answers; the answer's `customInfo.oauth2` says whether tokens are needed;
- it sends **heartbeats** at the interval the NRF sets, registers again if the NRF has forgotten it, and **deregisters** on shutdown;
- it **finds** the AMF and SMF services it calls through the NRF (`GET /nnrf-disc/v1/nf-instances`), unless `free5gc.amf-url` / `free5gc.smf-url` name them;
- it gets a **token** per service (`POST /oauth2/token`, client credentials, as an AF), and keeps it until shortly before it expires.

Until the registration succeeds, the status and location answer 500 naming the NRF; subscribers and cells need only Mongo. The NRF must have `cert/af.pem` (free5GC ships it) to issue an AF's certificate.

### What answers 501, and why

Each of these answers `501 Not Implemented` with an RFC 9457 problem whose `detail` gives the reason below in short. Nothing stands behind them: no service, store or configuration.

**AS sessions with QoS** (every `/3gpp-as-session-with-qos/v1/…` operation). In free5GC, a QoS flow the PCF adds for an app session never reaches the UE or the RAN (from the code of v4.3.0 and of its later `main`; not from a test on a running core):

- The PCF (`pcf/internal/sbi/processor/policyauthorization.go`) takes the 5QI from the media component's `medType` alone (AUDIO → 1, VIDEO and APPLICATION → 2, anything else → 9). It ignores `qosReference`, `resPrio` and the pre-emption fields, fixes the ARP priority at 8, and uses the bit rates only for a 5QI up to 4.
- It then notifies the SMF, whose `HandleSMPolicyUpdateNotify` (`smf/internal/sbi/processor/notifier.go`) applies the PCC rules and calls `ActivateUPFSession(smContext, nil)`: PFCP to the UPF only.
- No N1 PDU Session Modification Command and no N2 PDU Session Resource Modify is ever sent for it: `BuildGSMPDUSessionModificationCommand` has no caller, and `BuildPDUSessionResourceModifyRequestTransfer` is used only for a UE-requested modification (`pdu_session.go`).

So the UE gets no QoS rule, and the gNB no QoS flow or DRB: an AS session would report QoS the network doesn't give.

**Quality profiles** (`/quality-profile`, `/quality-profile/{name}`). A profile exists to be named in an AS session's `qosReference`. With no AS sessions, and a PCF that ignores `qosReference` anyway, nothing could realize a profile, and listing profiles would advertise QoS the core can't deliver.

**SIM and device swaps** (`/subscriber/swaps`). Nothing records when a free5GC subscriber's IMSI or device changes, and the AMF exposes no UE's IMEISV (PEI) through an API this app can use, so there is no device to compare. The spec's 404 ("nothing recorded yet") would wrongly suggest a swap could be recorded later.

### Correlation

Every request may carry an `x-correlator` header, as in CAMARA APIs; camara-tep's services send theirs on every TEP call. The response carries it back, errors included, every log line of the request has it (the ECS `correlator` field, or `[…]` in plain text), and every call to the NRF, AMF and SMF carries it on. Without one, the logs get a generated UUID and the response none. The TEP operations declare the header, so an invalid one (not up to 256 of `a-zA-Z0-9-_:;./<>{}`) is a 400. The 3GPP AsSessionWithQoS operations don't declare it, but get the same echo and logs.

### Errors

Every error is an RFC 9457 problem (`application/problem+json`) with `status`, `title`, `detail` and `instance`. A 400 caused by one field adds the 3GPP `invalidParams` (`[{"param": "/dataNetworks/0/sd", "reason": "…"}]`). A failing NRF, AMF or SMF is a 500 whose detail names it, e.g. `The free5GC AMF (namf-oam) answered 503`.

## Configuration

| Variable | Default | |
|---|---|---|
| `MONGODB_URI` | `mongodb://localhost:27017/free5gc` | The free5GC database |
| `NRF_URI` | `http://127.0.0.10:8000` | The NRF's API root |
| `NF_INSTANCE_ID` | a new UUID v4 at every start | This app's NF instance id; must be a UUID v4 |
| `REGISTER_ADDRESS` | none | An IPv4 address or FQDN for this app's NF profile (no network function calls it) |
| `NRF_RETRY_INTERVAL` | `2s` | Between registration attempts, doubling up to a minute |
| `AMF_URL`, `SMF_URL` | found through the NRF | The AMF's and SMF's API roots, e.g. `http://127.0.0.18:8000` |
| `NF_CONNECT_TIMEOUT`, `NF_READ_TIMEOUT` | `2s`, `5s` | For every call to the NRF, AMF and SMF |
| `SERVING_PLMN_ID` | `20893` | The PLMN a new subscriber's data is stored under |
| `SERVER_PORT`, `MANAGEMENT_PORT` | `8080`, `8081` | API, and actuator (health, info, prometheus) |
| `LOG_FORMAT` | `ecs` | Structured console logs; empty for plain text |
| `ACCESS_LOG_ENABLED` | `true` | One log line per API request (see [Logging](#logging)) |
| `SPRINGDOC_ENABLED` | `true` | Swagger UI and `/v3/api-docs` |
| `SHUTDOWN_TIMEOUT` | `20s` | Graceful shutdown |

**Home PLMNs.** `tep.home-plmns` lists the home PLMNs, each as MCC + MNC with the MNC at its own length, quoted so YAML keeps the leading zeros:

```yaml
tep:
  home-plmns:
    - "20893"
    - "310410"   # a 3-digit MNC
```

As an environment variable, `TEP_HOMEPLMNS=20893,310410`. A UE served by any other PLMN has `roaming: true` in its status. An entry that isn't 5 or 6 digits stops the app from starting. Without the list, statuses have no `roaming`. The `local` profile sets `20893`, free5GC's sample PLMN.

Readiness includes Mongo: without the database no request can be answered, so the pod leaves the Service until Mongo is back.

## Logging

Logged the way camara-tep's services log. Logs are ECS JSON on stdout by default (`LOG_FORMAT=ecs`); `LOG_FORMAT=` (empty) or the `local` profile gives plain text.

**One line per API request**, once it's answered (`AccessLogFilter`). Actuator, Swagger UI and the spec files are left out (`em.access-log.exclude`); `ACCESS_LOG_ENABLED=false` turns it off.

```
POST /tep-api/v1/subscriber/status 404 12ms
```

| Field | Content |
|---|---|
| `http.request.method`, `url.path` | The path only, never the query string; a phone number in it is masked |
| `http.route` | The matched route template, when a controller answered |
| `http.response.status_code` | The HTTP status |
| `error.type` | The exception behind a problem answer, if any |
| `event.duration` | Nanoseconds |

**One line per call this app makes** (logger `gr.pnet.em.OutboundCalls`): to the NRF, AMF and SMF, e.g. `AMF GET /namf-oam/v1/registered-ue-context/imsi-208930000000001 200 4ms`, with `call.target`, `call.method`, `call.status_code` and `event.duration`. A call with no answer is a WARN. `LOGGING_LEVEL_GR_PNET_EM_OUTBOUNDCALLS=WARN` keeps only those.

| Level | When |
|---|---|
| INFO | Requests answered below 500, calls to free5GC, the NRF registration, the home PLMNs at startup |
| WARN | Requests answered 5xx (plus a line with the free5GC cause), calls with no answer, failed registrations and heartbeats, no home PLMNs at startup |
| ERROR | Unexpected errors, with the stack trace (a bug) |

**Never logged:** request or response bodies, query strings, subscriber credentials, and exception messages from a request, except the masked free5GC cause of a 5xx. Phone numbers that do appear are masked, e.g. `+3069******78`. The AMF's OAM paths carry the SUPI, which the outbound call lines show.

## Running locally

Requirements: JDK 17+ (Maven comes through the bundled wrapper) and a MongoDB.

```bash
# Against a single-host free5GC (Mongo on 127.0.0.1, NRF on 127.0.0.10:8000; the AMF and SMF are found through it)
SPRING_PROFILES_ACTIVE=local ./mvnw spring-boot:run
```

Swagger UI is at http://localhost:8080/. To create a subscriber:

```bash
curl -i -X POST -H 'Content-Type: application/json' http://localhost:8080/tep-api/v1/subscriber --data '{
  "imsi": "208930000000001", "phoneNumber": "0900000001", "authenticationManagementField": "8000",
  "permanentKeyValue": "8baf473f2f8fd09487cccbd7097c6862", "opcValue": "8e27b6af0e692e750f32667a3b14605d",
  "dataNetworks": [{"dnn": "internet", "sst": "1", "sd": "010203"}]}'
```

## Building and testing

```bash
./mvnw verify    # unit, web and integration tests, and the 80% line-coverage gate
```

The integration tests (`*IT`) run the whole app against a real MongoDB, with the NRF, AMF and SMF stubbed by one HTTP server. Mongo is `TEST_MONGODB_URI` if set (CI: a `mongo:7` service container), otherwise Testcontainers starts one, which needs Docker. Without either, `./mvnw verify -DskipITs -Dcoverage.enforce=false` runs the rest (the gate counts the integration tests, which cover the Mongo code). Generated code is excluded from coverage.

## Deploying

**Image.** Jib builds it, with no Dockerfile. It is based on `eclipse-temurin:17-jre`, runs as uid 10001 and exposes ports 8080 and 8081:

```bash
./mvnw -DskipTests package jib:dockerBuild    # free5gc-em:local in the local Docker
```

**Helm.** [charts/free5gc-em](charts/free5gc-em) is a hardened chart: non-root, read-only root filesystem, probes on the management port, and an optional Ingress, HPA, PDB and ServiceMonitor. Set:
- `nrf.uri`, the NRF (default `http://nrf-nnrf:8000`, the free5gc-helm charts' NRF Service), and optionally `nrf.registerAddress` (default this release's Service) and `nrf.nfInstanceId` (default a new one per pod and start)
- `config.amfUrl` and `config.smfUrl`, only to skip discovery
- the Mongo URI, from an existing Secret (`mongodb.existingSecret`, key `MONGODB_URI`) or from `mongodb.uri` (default `mongodb://mongodb:27017/free5gc`, the free5gc-helm charts' MongoDB)
- `config.servingPlmnId`, the default serving PLMN of new subscribers
- `homePlmns`, the home PLMNs, a list such as `["20893"]`, passed as `TEP_HOMEPLMNS`

Every pod registers with the NRF as an AF of its own.

## Releases

A tag `vX.Y.Z` releases, through GitHub Actions ([ci.yml](.github/workflows/ci.yml)):

| Tag `v1.0.0` produces | |
|---|---|
| Maven version | `1.0.0` (`-Drevision`) |
| Image | `docker.io/pnetrepo/free5gc-em:v1.0.0` (also short SHA, `latest`) |
| Chart | `oci://registry-1.docker.io/pnetrepo/free5gc-em-chart`, version `1.0.0`, appVersion `v1.0.0` |
| GitHub Release | `v1.0.0`, with notes generated from the commits |

Pull requests and pushes to `main` run `test` and `helm-lint`. Publishing uses the organization secrets `DOCKERHUB_USERNAME` and `DOCKERHUB_TOKEN`, and the variable `DOCKERHUB_NAMESPACE` (`pnetrepo`).

See [CONTRIBUTING.md](CONTRIBUTING.md) for conventions, adding an operation and syncing the TEP spec.

## License

Copyright 2026 P-NET New Generation Emerging Networks & Verticals Private Company.

Licensed under the [Apache License, Version 2.0](LICENSE). You may use, modify and redistribute this work, provided you keep the copyright and license notices and include the [NOTICE](NOTICE) file in what you distribute. The 3GPP API specifications in this repository keep their own copyright; see [NOTICE](NOTICE).
