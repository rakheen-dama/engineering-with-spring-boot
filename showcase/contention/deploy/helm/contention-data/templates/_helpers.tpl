{{- define "contention-data.labels" -}}
app.kubernetes.io/part-of: contention
app.kubernetes.io/managed-by: {{ .Release.Service }}
helm.sh/chart: {{ .Chart.Name }}-{{ .Chart.Version }}
{{- end -}}
