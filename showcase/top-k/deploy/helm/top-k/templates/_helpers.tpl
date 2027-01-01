{{/* Common labels; workloads add dueslip.selector (name, instance). */}}
{{- define "dueslip.labels" -}}
app.kubernetes.io/part-of: top-k
app.kubernetes.io/managed-by: {{ .Release.Service }}
helm.sh/chart: {{ .Chart.Name }}-{{ .Chart.Version }}
{{- end -}}

{{/* Selector labels of one workload: (dict "root" $ "name" $name) */}}
{{- define "dueslip.selector" -}}
app.kubernetes.io/name: {{ .name }}
app.kubernetes.io/instance: {{ .root.Release.Name }}
{{- end -}}

{{/* One workload's pods as a NetworkPolicy peer. */}}
{{- define "dueslip.pods" -}}
- podSelector: { matchLabels: { {{ include "dueslip.selector" . | replace "\n" ", " }} } }
{{- end -}}

{{/* Whether a workload is installed: the stand-in only with desks.enabled. */}}
{{- define "dueslip.enabled" -}}
{{- if or (not (index .root.Values.services .name).standIn) .root.Values.desks.enabled -}}true{{- end -}}
{{- end -}}

{{/* The fewest pods a workload runs: the HPA's minimum, or its replicas. */}}
{{- define "dueslip.minReplicas" -}}
{{- if and .svc.autoscaling .svc.autoscaling.enabled -}}{{ .svc.autoscaling.minReplicas }}{{- else -}}{{ .svc.replicas }}{{- end -}}
{{- end -}}

{{/* Whether a workload reads the opening figures: who has a database, if there are any. */}}
{{- define "dueslip.opening" -}}
{{- if and .svc.database .root.Values.openingFigures -}}true{{- end -}}
{{- end -}}

{{- /*
Refuses values with which every service rolling out at once, at full scale, could ask the database for more connections than it
has. Per service: the HPA's maximum (or the replicas), a rollout's extra pod, and as many again that are leaving, each with all its
connections. Kubernetes doesn't count a leaving pod any more, but it may keep its connections for as long as its grace period. The
stand-in is replaced by stopping it first, so there is never more than one.
*/ -}}
{{- define "dueslip.checkConnections" -}}
{{- $root := . -}}
{{- $wanted := int64 .Values.database.reservedConnections -}}
{{- range $name, $svc := .Values.services -}}
{{- if and $svc.database (include "dueslip.enabled" (dict "root" $root "name" $name)) -}}
{{- $steady := int64 $svc.replicas -}}
{{- if and $svc.autoscaling $svc.autoscaling.enabled }}{{ $steady = int64 $svc.autoscaling.maxReplicas }}{{ end -}}
{{- $most := ternary $steady (add $steady $root.Values.rollout.maxSurge $steady) (eq true $svc.standIn) -}}
{{- $wanted = add $wanted (mul $most $svc.dbConnections) -}}
{{- end -}}
{{- end -}}
{{- if gt $wanted (int64 .Values.database.maxConnections) -}}
{{- fail (printf "the services could ask for %v connections, but database.maxConnections is %v" $wanted .Values.database.maxConnections) -}}
{{- end -}}
{{- end -}}

{{/* A database's JDBC URL: (dict "root" $ "name" $database) */}}
{{- define "dueslip.jdbcUrl" -}}
{{- $db := .root.Values.database -}}
jdbc:postgresql://{{ $db.host }}:{{ $db.port }}/{{ .name }}{{ with $db.jdbcParams }}?{{ . }}{{ end }}
{{- end -}}

{{- define "dueslip.image" -}}
{{- $v := .root.Values.image -}}
{{- if $v.registry -}}{{ $v.registry }}/{{- end -}}{{ $v.repository }}/{{ .name }}:{{ $v.tag }}
{{- end -}}

{{- define "dueslip.url" -}}
http://{{ .name }}:{{ (index .root.Values.services .name).port }}
{{- end -}}

{{/* A workload's actuator: its Service's management port. */}}
{{- define "dueslip.managementUrl" -}}
http://{{ .name }}:{{ (index .root.Values.services .name).managementPort }}
{{- end -}}

{{/* A NetworkPolicy peer list that must not be empty: Kubernetes reads an empty "to" as "anywhere". */}}
{{- define "dueslip.peers" -}}
{{- if not .peers }}{{ fail (printf "networkPolicy.%s is empty, which would allow every destination: list its peers, or set networkPolicy.enabled=false" .name) }}{{ end -}}
{{- toYaml .peers -}}
{{- end }}

{{/* Environment variables from a map of Secret suffix -> variables: (dict "root" $ "from" $map) */}}
{{- define "dueslip.secretEnv" -}}
{{- $root := .root }}
{{- range $suffix, $keys := .from }}
{{- range $keys }}
- name: {{ . }}
  valueFrom: { secretKeyRef: { name: {{ $root.Values.secrets.prefix }}{{ $suffix }}, key: {{ . }} } }
{{- end }}
{{- end }}
{{- end -}}
