{{/* Common labels; workloads add kerb.selector (name, instance). */}}
{{- define "kerb.labels" -}}
app.kubernetes.io/part-of: uber
app.kubernetes.io/managed-by: {{ .Release.Service }}
helm.sh/chart: {{ .Chart.Name }}-{{ .Chart.Version }}
{{- end -}}

{{/* Selector labels of one workload: (dict "root" $ "name" $name) */}}
{{- define "kerb.selector" -}}
app.kubernetes.io/name: {{ .name }}
app.kubernetes.io/instance: {{ .root.Release.Name }}
{{- end -}}

{{/* One workload's pods as a NetworkPolicy peer. */}}
{{- define "kerb.pods" -}}
- podSelector: { matchLabels: { {{ include "kerb.selector" . | replace "\n" ", " }} } }
{{- end -}}

{{/* Whether a workload is installed: the stand-in only with city.enabled. */}}
{{- define "kerb.enabled" -}}
{{- if or (not (index .root.Values.services .name).standIn) .root.Values.city.enabled -}}true{{- end -}}
{{- end -}}

{{/* The fewest pods a workload runs: the HPA's minimum, or its replicas. */}}
{{- define "kerb.minReplicas" -}}
{{- if and .svc.autoscaling .svc.autoscaling.enabled -}}{{ .svc.autoscaling.minReplicas }}{{- else -}}{{ .svc.replicas }}{{- end -}}
{{- end -}}

{{- /*
Refuses values with which a rollout at full scale could ask the database for more connections than it may: the HPA's maximum (or the
replicas), a rollout's extra pod, and as many again that are leaving, each with its pool. Kubernetes doesn't count a leaving pod any
more, but it may keep its connections for as long as its grace period.
*/ -}}
{{- define "kerb.checkConnections" -}}
{{- $root := . -}}
{{- $wanted := int64 .Values.database.reservedConnections -}}
{{- range $name, $svc := .Values.services -}}
{{- if and $svc.database (include "kerb.enabled" (dict "root" $root "name" $name)) -}}
{{- $steady := int64 $svc.replicas -}}
{{- if and $svc.autoscaling $svc.autoscaling.enabled }}{{ $steady = int64 $svc.autoscaling.maxReplicas }}{{ end -}}
{{- $most := ternary $steady (add $steady $root.Values.rollout.maxSurge $steady) (eq true $svc.standIn) -}}
{{- $wanted = add $wanted (mul $most $svc.databasePool) -}}
{{- end -}}
{{- end -}}
{{- if gt $wanted (int64 .Values.database.maxConnections) -}}
{{- fail (printf "the services could ask for %v connections, but database.maxConnections is %v" $wanted .Values.database.maxConnections) -}}
{{- end -}}
{{- end -}}

{{- define "kerb.image" -}}
{{- $v := .root.Values.image -}}
{{- if $v.registry -}}{{ $v.registry }}/{{- end -}}{{ $v.repository }}/{{ .name }}:{{ $v.tag }}
{{- end -}}

{{- define "kerb.url" -}}
http://{{ .name }}:{{ (index .root.Values.services .name).port }}
{{- end -}}

{{/* A workload's actuator: its Service's management port. */}}
{{- define "kerb.managementUrl" -}}
http://{{ .name }}:{{ (index .root.Values.services .name).managementPort }}
{{- end -}}

{{/* Who answers for the maps and the push provider. */}}
{{- define "kerb.partnersUrl" -}}
{{- if .Values.city.enabled -}}{{ include "kerb.url" (dict "root" . "name" "city") }}
{{- else -}}{{ required "partners.url is required without the stand-in" .Values.partners.url }}
{{- end -}}
{{- end -}}

{{/* A NetworkPolicy peer list that must not be empty: Kubernetes reads an empty "to" as "anywhere". */}}
{{- define "kerb.peers" -}}
{{- if not .peers }}{{ fail (printf "networkPolicy.%s is empty, which would allow every destination: list its peers, or set networkPolicy.enabled=false" .name) }}{{ end -}}
{{- toYaml .peers -}}
{{- end }}

{{/* Environment variables from a map of Secret suffix -> variables: (dict "root" $ "from" $map) */}}
{{- define "kerb.secretEnv" -}}
{{- $root := .root }}
{{- range $suffix, $keys := .from }}
{{- range $keys }}
- name: {{ . }}
  valueFrom: { secretKeyRef: { name: {{ $root.Values.secrets.prefix }}{{ $suffix }}, key: {{ . }} } }
{{- end }}
{{- end }}
{{- end -}}
