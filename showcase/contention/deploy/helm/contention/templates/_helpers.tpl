{{/* Common labels; workloads add contention.selector (name, instance). */}}
{{- define "contention.labels" -}}
app.kubernetes.io/part-of: contention
app.kubernetes.io/managed-by: {{ .Release.Service }}
helm.sh/chart: {{ .Chart.Name }}-{{ .Chart.Version }}
{{- end -}}

{{/* Selector labels of one workload: (dict "root" $ "name" $name) */}}
{{- define "contention.selector" -}}
app.kubernetes.io/name: {{ .name }}
app.kubernetes.io/instance: {{ .root.Release.Name }}
{{- end -}}

{{/* Whether a workload is installed: the crowd only with crowd.enabled. */}}
{{- define "contention.enabled" -}}
{{- if or (not .svc.demo) .root.Values.crowd.enabled -}}true{{- end -}}
{{- end -}}

{{- /* The most pods of the app at any moment: the HPA's maximum (or the replicas), and a rollout's extra pod. */ -}}
{{- define "contention.mostAppPods" -}}
{{- $app := .Values.services.app -}}
{{- $steady := $app.replicas -}}
{{- if and $app.autoscaling $app.autoscaling.enabled }}{{ $steady = $app.autoscaling.maxReplicas }}{{ end -}}
{{- add $steady .Values.rollout.maxSurge -}}
{{- end -}}

{{- /*
Refuses values with which a rollout at full scale could ask the database for more connections than it has:
most pods x pool + what is kept for others (superuser slots, the operator, monitoring, an operator's psql).
*/ -}}
{{- define "contention.checkConnections" -}}
{{- $wanted := add (mul (int (include "contention.mostAppPods" .)) .Values.database.poolPerPod) .Values.database.reservedConnections -}}
{{- if gt $wanted (int64 .Values.database.maxConnections) -}}
{{- fail (printf "up to %s app pods x a pool of %v + %v kept for others = %v connections, but database.maxConnections is %v" (include "contention.mostAppPods" .) .Values.database.poolPerPod .Values.database.reservedConnections $wanted .Values.database.maxConnections) -}}
{{- end -}}
{{- end -}}

{{/* The fewest pods a workload runs: the HPA's minimum, or its replicas. */}}
{{- define "contention.minReplicas" -}}
{{- if and .svc.autoscaling .svc.autoscaling.enabled -}}{{ .svc.autoscaling.minReplicas }}{{- else -}}{{ .svc.replicas }}{{- end -}}
{{- end -}}

{{- define "contention.image" -}}
{{- $v := .root.Values.image -}}
{{- if $v.registry -}}{{ $v.registry }}/{{- end -}}{{ $v.repository }}/{{ .name }}:{{ $v.tag }}
{{- end -}}

{{- define "contention.url" -}}
http://{{ .name }}:{{ (index .root.Values.services .name).port }}
{{- end -}}

{{- /* A workload's actuator: its Service's management port. */ -}}
{{- define "contention.managementUrl" -}}
http://{{ .name }}:{{ (index .root.Values.services .name).managementPort }}
{{- end -}}

{{/* A NetworkPolicy peer list that must not be empty: Kubernetes reads an empty "to" as "anywhere". */}}
{{- define "contention.peers" -}}
{{- if not .peers }}{{ fail (printf "networkPolicy.%s is empty, which would allow every destination: list its peers, or set networkPolicy.enabled=false" .name) }}{{ end -}}
{{- toYaml .peers -}}
{{- end }}
