{{/* Common labels; workloads add bench.selector (name, instance). */}}
{{- define "bench.labels" -}}
app.kubernetes.io/part-of: youtube
app.kubernetes.io/managed-by: {{ .Release.Service }}
helm.sh/chart: {{ .Chart.Name }}-{{ .Chart.Version }}
{{- end -}}

{{/* Selector labels of one workload: (dict "root" $ "name" $name) */}}
{{- define "bench.selector" -}}
app.kubernetes.io/name: {{ .name }}
app.kubernetes.io/instance: {{ .root.Release.Name }}
{{- end -}}

{{/* One workload's pods as a NetworkPolicy peer. */}}
{{- define "bench.pods" -}}
- podSelector: { matchLabels: { {{ include "bench.selector" . | replace "\n" ", " }} } }
{{- end -}}

{{/* The fewest pods a workload runs: the HPA's minimum, or its replicas. */}}
{{- define "bench.minReplicas" -}}
{{- if .autoscaling.enabled -}}{{ .autoscaling.minReplicas }}{{- else -}}{{ .replicas }}{{- end -}}
{{- end -}}

{{- /*
Refuses values with which a rollout at full scale could ask the database for more connections than it may: the HPA's maximum (or the
replicas), a rollout's extra pod, and as many again that are leaving, each with its pool. Kubernetes doesn't count a leaving pod any
more, but it may keep its connections for as long as its grace period.
*/ -}}
{{- define "bench.checkConnections" -}}
{{- $root := . -}}
{{- $wanted := int64 .Values.database.reservedConnections -}}
{{- range $name, $svc := .Values.services -}}
{{- if $svc.database -}}
{{- $steady := int64 (ternary $svc.autoscaling.maxReplicas $svc.replicas $svc.autoscaling.enabled) -}}
{{- $wanted = add $wanted (mul (add $steady $root.Values.rollout.maxSurge $steady) $svc.databasePool) -}}
{{- end -}}
{{- end -}}
{{- if gt $wanted (int64 .Values.database.maxConnections) -}}
{{- fail (printf "the services could ask for %v connections, but database.maxConnections is %v" $wanted .Values.database.maxConnections) -}}
{{- end -}}
{{- end -}}

{{- define "bench.image" -}}
{{- $v := .root.Values.image -}}
{{- if $v.registry -}}{{ $v.registry }}/{{- end -}}{{ $v.repository }}/{{ .name }}:{{ $v.tag }}
{{- end -}}

{{/* A NetworkPolicy peer list that must not be empty: Kubernetes reads an empty "to" as "anywhere". */}}
{{- define "bench.peers" -}}
{{- if not .peers }}{{ fail (printf "networkPolicy.%s is empty, which would allow every destination: list its peers, or set networkPolicy.enabled=false" .name) }}{{ end -}}
{{- toYaml .peers -}}
{{- end }}

{{/* DNS as an egress rule. */}}
{{- define "bench.dns" -}}
- to:                                # DNS
    - namespaceSelector: { matchLabels: { kubernetes.io/metadata.name: kube-system } }
      podSelector: { matchLabels: { k8s-app: kube-dns } }
  ports: [{ port: 53, protocol: UDP }, { port: 53, protocol: TCP }]
{{- end -}}
