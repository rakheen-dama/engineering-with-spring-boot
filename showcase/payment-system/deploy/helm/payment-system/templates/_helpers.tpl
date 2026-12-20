{{/* Common labels; workloads add pay.selector (name, instance). */}}
{{- define "pay.labels" -}}
app.kubernetes.io/part-of: payment-system
app.kubernetes.io/managed-by: {{ .Release.Service }}
helm.sh/chart: {{ .Chart.Name }}-{{ .Chart.Version }}
{{- end -}}

{{/* Selector labels of one workload: (dict "root" $ "name" $name) */}}
{{- define "pay.selector" -}}
app.kubernetes.io/name: {{ .name }}
app.kubernetes.io/instance: {{ .root.Release.Name }}
{{- end -}}

{{/* One workload's pods as a NetworkPolicy peer. */}}
{{- define "pay.pods" -}}
- podSelector: { matchLabels: { {{ include "pay.selector" . | replace "\n" ", " }} } }
{{- end -}}

{{/* Whether a workload is installed: the stand-ins only with standIns.enabled. Connect always is. */}}
{{- define "pay.enabled" -}}
{{- if eq .name "connect" -}}true
{{- else if or (not (index .root.Values.services .name).standIn) .root.Values.standIns.enabled -}}true
{{- end -}}
{{- end -}}

{{/* The fewest pods a workload runs: the HPA's minimum, or its replicas. */}}
{{- define "pay.minReplicas" -}}
{{- if and .svc.autoscaling .svc.autoscaling.enabled -}}{{ .svc.autoscaling.minReplicas }}{{- else -}}{{ .svc.replicas }}{{- end -}}
{{- end -}}

{{- define "pay.image" -}}
{{- $v := .root.Values.image -}}
{{- if $v.registry -}}{{ $v.registry }}/{{- end -}}{{ $v.repository }}/{{ .name }}:{{ $v.tag }}
{{- end -}}

{{- define "pay.url" -}}
http://{{ .name }}:{{ (index .root.Values.services .name).port }}
{{- end -}}

{{/* A workload's actuator: its Service's management port. */}}
{{- define "pay.managementUrl" -}}
http://{{ .name }}:{{ (index .root.Values.services .name).managementPort }}
{{- end -}}

{{- define "pay.cardNetworkUrl" -}}
{{- if .Values.standIns.enabled -}}{{ include "pay.url" (dict "root" . "name" "card-network") }}
{{- else -}}{{ required "cardNetwork.url is required without the stand-ins" .Values.cardNetwork.url }}
{{- end -}}
{{- end -}}

{{/* A NetworkPolicy peer list that must not be empty: Kubernetes reads an empty "to" as "anywhere". */}}
{{- define "pay.peers" -}}
{{- if not .peers }}{{ fail (printf "networkPolicy.%s is empty, which would allow every destination: list its peers, or set networkPolicy.enabled=false" .name) }}{{ end -}}
{{- toYaml .peers -}}
{{- end }}

{{/* Environment variables from a map of Secret suffix -> variables: (dict "root" $ "from" $map) */}}
{{- define "pay.secretEnv" -}}
{{- $root := .root }}
{{- range $suffix, $keys := .from }}
{{- range $keys }}
- name: {{ . }}
  valueFrom: { secretKeyRef: { name: {{ $root.Values.secrets.prefix }}{{ $suffix }}, key: {{ . }} } }
{{- end }}
{{- end }}
{{- end -}}

{{/* DNS, which every policy allows. */}}
{{- define "pay.dns" -}}
- to:                                # DNS
    - namespaceSelector: { matchLabels: { kubernetes.io/metadata.name: kube-system } }
      podSelector: { matchLabels: { k8s-app: kube-dns } }
  ports: [{ port: 53, protocol: UDP }, { port: 53, protocol: TCP }]
{{- end -}}
