{{- define "data.labels" -}}
app.kubernetes.io/part-of: payment-system
app.kubernetes.io/managed-by: {{ .Release.Service }}
helm.sh/chart: {{ .Chart.Name }}-{{ .Chart.Version }}
{{- end -}}

{{/* The app chart's pods, by name, as a NetworkPolicy peer. An empty list would mean "everybody": refused. */}}
{{- define "data.clients" -}}
{{- if not . }}{{ fail "a data store without clients would be open to every pod: list them" }}{{ end -}}
- podSelector:
    matchExpressions:
      - key: app.kubernetes.io/name
        operator: In
        values: [{{ join ", " . }}]
    matchLabels:
      app.kubernetes.io/part-of: payment-system
{{- end -}}
