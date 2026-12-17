{{- define "webhooks-data.labels" -}}
app.kubernetes.io/part-of: webhooks
app.kubernetes.io/managed-by: {{ .Release.Service }}
helm.sh/chart: {{ .Chart.Name }}-{{ .Chart.Version }}
{{- end -}}
