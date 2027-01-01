{{- define "data.labels" -}}
app.kubernetes.io/part-of: youtube
app.kubernetes.io/managed-by: {{ .Release.Service }}
helm.sh/chart: {{ .Chart.Name }}-{{ .Chart.Version }}
{{- end -}}

{{/* Benchreel's pods, by name, as a NetworkPolicy peer. An empty list would mean "everybody": refused. */}}
{{- define "data.clients" -}}
{{- if not . }}{{ fail "a data store without clients would be open to every pod: list them" }}{{ end -}}
- podSelector:
    matchExpressions:
      - key: app.kubernetes.io/name
        operator: In
        values: [{{ join ", " . }}]
    matchLabels:
      app.kubernetes.io/part-of: youtube
{{- end -}}

{{/* DNS as an egress rule. */}}
{{- define "data.dns" -}}
- to:
    - namespaceSelector: { matchLabels: { kubernetes.io/metadata.name: kube-system } }
      podSelector: { matchLabels: { k8s-app: kube-dns } }
  ports: [{ port: 53, protocol: UDP }, { port: 53, protocol: TCP }]
{{- end -}}

{{/* Every Postgres role of every cluster, as a comma-separated list. */}}
{{- define "data.roles" -}}
{{- $roles := list -}}
{{- range .Values.postgres.clusters }}{{ range .databases }}{{ $roles = append $roles .owner }}{{ end }}{{ end -}}
{{- join "," (uniq $roles) -}}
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

{{- define "data.containerSecurity" -}}
allowPrivilegeEscalation: false
readOnlyRootFilesystem: true
capabilities: { drop: [ALL] }
{{- end -}}
