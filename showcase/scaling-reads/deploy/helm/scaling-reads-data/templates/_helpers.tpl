{{- define "data.labels" -}}
app.kubernetes.io/part-of: scaling-reads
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
      app.kubernetes.io/part-of: scaling-reads
{{- end -}}

{{/* A Secret's value: the one it has, or a new random one: (dict "root" $ "name" .. "key" ..) */}}
{{- define "data.kept" -}}
{{- $existing := lookup "v1" "Secret" .root.Release.Namespace .name -}}
{{- if and $existing (hasKey $existing.data .key) -}}
{{ index $existing.data .key }}
{{- else -}}
{{ randAlphaNum 32 | b64enc }}
{{- end -}}
{{- end -}}
