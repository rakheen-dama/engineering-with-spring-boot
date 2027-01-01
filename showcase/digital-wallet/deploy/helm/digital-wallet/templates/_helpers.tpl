{{/* Common labels; workloads add penny.selector (name, instance). */}}
{{- define "penny.labels" -}}
app.kubernetes.io/part-of: digital-wallet
app.kubernetes.io/managed-by: {{ .Release.Service }}
helm.sh/chart: {{ .Chart.Name }}-{{ .Chart.Version }}
{{- end -}}

{{/* Selector labels of one workload: (dict "root" $ "name" $name) */}}
{{- define "penny.selector" -}}
app.kubernetes.io/name: {{ .name }}
app.kubernetes.io/instance: {{ .root.Release.Name }}
{{- end -}}

{{/* One workload's pods as a NetworkPolicy peer. */}}
{{- define "penny.pods" -}}
- podSelector: { matchLabels: { {{ include "penny.selector" . | replace "\n" ", " }} } }
{{- end -}}

{{/* Whether a workload is installed: the stand-in only with outsideWorld.enabled. */}}
{{- define "penny.enabled" -}}
{{- if or (not (index .root.Values.services .name).standIn) .root.Values.outsideWorld.enabled -}}true{{- end -}}
{{- end -}}

{{/* The fewest pods a workload runs: the HPA's minimum, or its replicas. */}}
{{- define "penny.minReplicas" -}}
{{- if and .svc.autoscaling .svc.autoscaling.enabled -}}{{ .svc.autoscaling.minReplicas }}{{- else -}}{{ .svc.replicas }}{{- end -}}
{{- end -}}

{{- /*
Refuses values with which every service rolling out at once, at full scale, could ask the database for more connections than it
has. Per service: the HPA's maximum (or the replicas), a rollout's extra pod, and as many again that are leaving, each with its
pool. Kubernetes doesn't count a leaving pod any more, but it may keep its connections for as long as its grace period. The
stand-in is replaced by stopping it first, so there is never more than one.
*/ -}}
{{- define "penny.checkConnections" -}}
{{- $root := . -}}
{{- $wanted := int64 .Values.database.reservedConnections -}}
{{- range $name, $svc := .Values.services -}}
{{- if and $svc.database (include "penny.enabled" (dict "root" $root "name" $name)) -}}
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

{{- define "penny.image" -}}
{{- $v := .root.Values.image -}}
{{- if $v.registry -}}{{ $v.registry }}/{{- end -}}{{ $v.repository }}/{{ .name }}:{{ $v.tag }}
{{- end -}}

{{- define "penny.url" -}}
http://{{ .name }}:{{ (index .root.Values.services .name).port }}
{{- end -}}

{{/* A workload's actuator: its Service's management port. */}}
{{- define "penny.managementUrl" -}}
http://{{ .name }}:{{ (index .root.Values.services .name).managementPort }}
{{- end -}}

{{- define "penny.networkUrl" -}}
{{- if .Values.outsideWorld.enabled -}}{{ include "penny.url" (dict "root" . "name" "outside-world") }}
{{- else -}}{{ required "network.url is required without the stand-in" .Values.network.url }}
{{- end -}}
{{- end -}}

{{/* A NetworkPolicy peer list that must not be empty: Kubernetes reads an empty "to" as "anywhere". */}}
{{- define "penny.peers" -}}
{{- if not .peers }}{{ fail (printf "networkPolicy.%s is empty, which would allow every destination: list its peers, or set networkPolicy.enabled=false" .name) }}{{ end -}}
{{- toYaml .peers -}}
{{- end }}

{{/* Environment variables from a map of Secret suffix -> variables: (dict "root" $ "from" $map) */}}
{{- define "penny.secretEnv" -}}
{{- $root := .root }}
{{- range $suffix, $keys := .from }}
{{- range $keys }}
- name: {{ . }}
  valueFrom: { secretKeyRef: { name: {{ $root.Values.secrets.prefix }}{{ $suffix }}, key: {{ . }} } }
{{- end }}
{{- end }}
{{- end -}}
