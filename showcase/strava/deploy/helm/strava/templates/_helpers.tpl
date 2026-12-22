{{/* Common labels; workloads add fell.selector (name, instance). */}}
{{- define "fell.labels" -}}
app.kubernetes.io/part-of: strava
app.kubernetes.io/managed-by: {{ .Release.Service }}
helm.sh/chart: {{ .Chart.Name }}-{{ .Chart.Version }}
{{- end -}}

{{/* Selector labels of one workload: (dict "root" $ "name" $name) */}}
{{- define "fell.selector" -}}
app.kubernetes.io/name: {{ .name }}
app.kubernetes.io/instance: {{ .root.Release.Name }}
{{- end -}}

{{/* One workload's pods as a NetworkPolicy peer. */}}
{{- define "fell.pods" -}}
- podSelector: { matchLabels: { {{ include "fell.selector" . | replace "\n" ", " }} } }
{{- end -}}

{{/* Whether a workload is installed: the stand-in only with the demo on. */}}
{{- define "fell.enabled" -}}
{{- if or (not (index .root.Values.services .name).standIn) .root.Values.demo -}}true
{{- end -}}
{{- end -}}

{{/* The fewest pods a workload runs: the HPA's minimum, or its replicas. */}}
{{- define "fell.minReplicas" -}}
{{- if and .svc.autoscaling .svc.autoscaling.enabled -}}{{ .svc.autoscaling.minReplicas }}{{- else -}}{{ .svc.replicas }}{{- end -}}
{{- end -}}

{{- define "fell.image" -}}
{{- $v := .root.Values.image -}}
{{- if $v.registry -}}{{ $v.registry }}/{{- end -}}{{ $v.repository }}/{{ .name }}:{{ $v.tag }}
{{- end -}}

{{- define "fell.url" -}}
http://{{ .name }}:{{ (index .root.Values.services .name).port }}
{{- end -}}

{{/* A workload's actuator: its Service's management port. */}}
{{- define "fell.managementUrl" -}}
http://{{ .name }}:{{ (index .root.Values.services .name).managementPort }}
{{- end -}}

{{/* One database's JDBC URL: (dict "root" $ "db" (dict "host" .. "name" ..)) */}}
{{- define "fell.jdbcUrl" -}}
{{- $d := .root.Values.database -}}
jdbc:postgresql://{{ .db.host }}:{{ $d.port }}/{{ .db.name }}{{ with $d.jdbcParams }}?{{ . }}{{ end }}
{{- end -}}

{{/* A NetworkPolicy peer list that must not be empty: Kubernetes reads an empty "to" as "anywhere". */}}
{{- define "fell.peers" -}}
{{- if not .peers }}{{ fail (printf "networkPolicy.%s is empty, which would allow every destination: list its peers, or set networkPolicy.enabled=false" .name) }}{{ end -}}
{{- toYaml .peers -}}
{{- end }}

{{/* Environment variables from a map of Secret suffix -> variables: (dict "root" $ "from" $map) */}}
{{- define "fell.secretEnv" -}}
{{- $root := .root }}
{{- range $suffix, $keys := .from }}
{{- range $keys }}
- name: {{ . }}
  valueFrom: { secretKeyRef: { name: {{ $root.Values.secrets.prefix }}{{ $suffix }}, key: {{ . }} } }
{{- end }}
{{- end }}
{{- end -}}

{{/* DNS, which every policy allows. */}}
{{- define "fell.dns" -}}
- to:                                # DNS
    - namespaceSelector: { matchLabels: { kubernetes.io/metadata.name: kube-system } }
      podSelector: { matchLabels: { k8s-app: kube-dns } }
  ports: [{ port: 53, protocol: UDP }, { port: 53, protocol: TCP }]
{{- end -}}
