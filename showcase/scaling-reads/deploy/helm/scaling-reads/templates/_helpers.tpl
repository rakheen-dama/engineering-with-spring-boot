{{/* Common labels; workloads add shop.selector (name, instance). */}}
{{- define "shop.labels" -}}
app.kubernetes.io/part-of: scaling-reads
app.kubernetes.io/managed-by: {{ .Release.Service }}
helm.sh/chart: {{ .Chart.Name }}-{{ .Chart.Version }}
{{- end -}}

{{/* Selector labels of one workload: (dict "root" $ "name" $name) */}}
{{- define "shop.selector" -}}
app.kubernetes.io/name: {{ .name }}
app.kubernetes.io/instance: {{ .root.Release.Name }}
{{- end -}}

{{/* One workload's pods as a NetworkPolicy peer. */}}
{{- define "shop.pods" -}}
- podSelector: { matchLabels: { {{ include "shop.selector" . | replace "\n" ", " }} } }
{{- end -}}

{{/* Whether a workload is installed: the visitors only with the demo on. */}}
{{- define "shop.enabled" -}}
{{- if or (not .svc.demo) .root.Values.visitors.enabled -}}true{{- end -}}
{{- end -}}

{{/* The fewest pods a workload runs: the HPA's minimum, or its replicas. */}}
{{- define "shop.minReplicas" -}}
{{- if and .svc.autoscaling .svc.autoscaling.enabled -}}{{ .svc.autoscaling.minReplicas }}{{- else -}}{{ .svc.replicas }}{{- end -}}
{{- end -}}

{{- /*
The most pods of the app that hold connections at any moment: the HPA's maximum (or the replicas), a rollout's extra pod, and as
many again that are leaving. Kubernetes doesn't count those any more and goes on to the next one, but each may keep its connections
for as long as its grace period (35 s), and a new pod can be ready after 10. More than all the old ones can't be leaving.
*/ -}}
{{- define "shop.mostAppPods" -}}
{{- $app := .Values.services.app -}}
{{- $steady := $app.replicas -}}
{{- if and $app.autoscaling $app.autoscaling.enabled }}{{ $steady = $app.autoscaling.maxReplicas }}{{ end -}}
{{- add $steady .Values.rollout.maxSurge $steady -}}
{{- end -}}

{{- /*
Refuses values with which a rollout at full scale could ask the database for more connections than it has:
most pods x pool + what is kept for others.
*/ -}}
{{- define "shop.checkConnections" -}}
{{- $wanted := add (mul (int (include "shop.mostAppPods" .)) .Values.database.poolPerPod) .Values.database.reservedConnections -}}
{{- if gt $wanted (int64 .Values.database.maxConnections) -}}
{{- fail (printf "up to %s app pods x a pool of %v + %v kept for others = %v connections, but database.maxConnections is %v" (include "shop.mostAppPods" .) .Values.database.poolPerPod .Values.database.reservedConnections $wanted .Values.database.maxConnections) -}}
{{- end -}}
{{- end -}}

{{- /* Refuses a page lifetime under 30 s, as the app does at its start: a mark must outlive every rebuild it has to refuse. */ -}}
{{- define "shop.checkCacheTtl" -}}
{{- $ttl := .Values.cache.ttl | toString -}}
{{- if not (regexMatch "^[0-9]+[sm]$" $ttl) }}{{ fail (printf "cache.ttl is %s: write it in seconds or minutes, e.g. 60s or 5m" $ttl) }}{{ end -}}
{{- $seconds := mul (int (regexFind "^[0-9]+" $ttl)) (ternary 60 1 (hasSuffix "m" $ttl)) -}}
{{- if lt (int $seconds) 30 }}{{ fail (printf "cache.ttl is %s, but the app needs at least 30s" $ttl) }}{{ end -}}
{{- end -}}

{{- define "shop.image" -}}
{{- $v := .root.Values.image -}}
{{- if $v.registry -}}{{ $v.registry }}/{{- end -}}{{ $v.repository }}/{{ .name }}:{{ $v.tag }}
{{- end -}}

{{- define "shop.url" -}}
http://{{ .name }}:{{ (index .root.Values.services .name).port }}
{{- end -}}

{{/* A workload's actuator: its Service's management port. */}}
{{- define "shop.managementUrl" -}}
http://{{ .name }}:{{ (index .root.Values.services .name).managementPort }}
{{- end -}}

{{/* A NetworkPolicy peer list that must not be empty: Kubernetes reads an empty "to" as "anywhere". */}}
{{- define "shop.peers" -}}
{{- if not .peers }}{{ fail (printf "networkPolicy.%s is empty, which would allow every destination: list its peers, or set networkPolicy.enabled=false" .name) }}{{ end -}}
{{- toYaml .peers -}}
{{- end }}
