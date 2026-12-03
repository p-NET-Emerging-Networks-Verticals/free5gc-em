{{- define "free5gc-em.name" -}}
{{- default (.Chart.Name | trimSuffix "-chart") .Values.nameOverride | trunc 63 | trimSuffix "-" }}
{{- end }}

{{- define "free5gc-em.fullname" -}}
{{- if .Values.fullnameOverride }}
{{- .Values.fullnameOverride | trunc 63 | trimSuffix "-" }}
{{- else }}
{{- $name := include "free5gc-em.name" . }}
{{- if contains $name .Release.Name }}
{{- .Release.Name | trunc 63 | trimSuffix "-" }}
{{- else }}
{{- printf "%s-%s" .Release.Name $name | trunc 63 | trimSuffix "-" }}
{{- end }}
{{- end }}
{{- end }}

{{- define "free5gc-em.chart" -}}
{{- printf "%s-%s" .Chart.Name .Chart.Version | replace "+" "_" | trunc 63 | trimSuffix "-" }}
{{- end }}

{{- define "free5gc-em.selectorLabels" -}}
app.kubernetes.io/name: {{ include "free5gc-em.name" . }}
app.kubernetes.io/instance: {{ .Release.Name }}
{{- end }}

{{- define "free5gc-em.labels" -}}
helm.sh/chart: {{ include "free5gc-em.chart" . }}
{{ include "free5gc-em.selectorLabels" . }}
app.kubernetes.io/version: {{ .Chart.AppVersion | quote }}
app.kubernetes.io/managed-by: {{ .Release.Service }}
app.kubernetes.io/part-of: tep
{{- end }}

{{- define "free5gc-em.serviceAccountName" -}}
{{- if .Values.serviceAccount.create }}
{{- default (include "free5gc-em.fullname" .) .Values.serviceAccount.name }}
{{- else }}
{{- default "default" .Values.serviceAccount.name }}
{{- end }}
{{- end }}

{{- define "free5gc-em.mongodbSecretName" -}}
{{- default (include "free5gc-em.fullname" .) .Values.mongodb.existingSecret }}
{{- end }}

{{- /*
The NRF URI, the register address and the Mongo URI are templates, so a chart that deploys free5GC too can point
them at its own release, e.g. "http://{{ .Release.Name }}-nrf-nnrf:8000"
*/}}
{{- define "free5gc-em.nrfUri" -}}
{{- tpl (required "nrf.uri is required" .Values.nrf.uri) . }}
{{- end }}

{{- /* The address in this app's NF profile: nrf.registerAddress, else this release's Service */}}
{{- define "free5gc-em.registerAddress" -}}
{{- default (printf "%s.%s.svc" (include "free5gc-em.fullname" .) .Release.Namespace) (tpl .Values.nrf.registerAddress .) }}
{{- end }}

{{- define "free5gc-em.mongodbUri" -}}
{{- tpl (required "mongodb.uri or mongodb.existingSecret is required" .Values.mongodb.uri) . }}
{{- end }}

{{- /* homePlmns, comma-separated, each as a string ("00101" keeps its leading zeros) */}}
{{- define "free5gc-em.homePlmns" -}}
{{- $plmns := list }}
{{- range .Values.homePlmns }}
{{- $plmns = append $plmns (toString .) }}
{{- end }}
{{- join "," $plmns }}
{{- end }}

{{- define "free5gc-em.image" -}}
{{- printf "%s:%s" .Values.image.repository (default .Chart.AppVersion .Values.image.tag) }}
{{- end }}
