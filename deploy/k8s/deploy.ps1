<#
.SYNOPSIS
  Builds the image and deploys the Case Management app to the current Kubernetes context.
.EXAMPLE
  ./deploy/k8s/deploy.ps1 -SeedPassword 'Str0ng-Initial-Pass!'                         # app only
  ./deploy/k8s/deploy.ps1 -SeedPassword '...' -TunnelToken 'eyJhIjoi...'                # app + Cloudflare Tunnel
#>
param(
    [Parameter(Mandatory = $true)][string]$SeedPassword,   # password of the demo users created on first start
    [string]$TunnelToken,                                  # Cloudflare Tunnel token (Zero Trust > Networks > Tunnels)
    [string]$Image = "case-management-app:1.0.0",
    [switch]$SkipBuild
)
$ErrorActionPreference = "Stop"
$root = Resolve-Path "$PSScriptRoot/../.."
$k8s  = $PSScriptRoot
$ns   = "case-mgmt"

Write-Host "Kubernetes context: $(kubectl config current-context)"

if (-not $SkipBuild) {
    Write-Host "==> Building image $Image"
    docker build -t $Image $root
    if ($LASTEXITCODE -ne 0) { throw "docker build failed" }
}

Write-Host "==> Namespace"
kubectl apply -f "$k8s/00-namespace.yaml"

Write-Host "==> Secrets (created once; existing values are kept)"
if (-not (kubectl get secret postgres-credentials -n $ns --ignore-not-found -o name)) {
    $dbPass = -join ((48..57) + (65..90) + (97..122) | Get-Random -Count 24 | ForEach-Object { [char]$_ })
    kubectl create secret generic postgres-credentials -n $ns --from-literal=username=caseapp --from-literal=password=$dbPass
}
kubectl create secret generic case-app-secrets -n $ns --from-literal=seed-password=$SeedPassword `
    --dry-run=client -o yaml | kubectl apply -f -

Write-Host "==> Rules ConfigMap from $root/rules"
kubectl create configmap case-rules -n $ns --from-file="$root/rules" --dry-run=client -o yaml | kubectl apply -f -

Write-Host "==> Database, app, autoscaler"
$existing = kubectl get deployment case-app -n $ns --ignore-not-found -o name
kubectl apply -f "$k8s/10-postgres.yaml" -f "$k8s/20-app-config.yaml" -f "$k8s/30-app.yaml" -f "$k8s/40-hpa.yaml"
kubectl rollout status statefulset/postgres -n $ns --timeout=180s
if ($existing -and -not $SkipBuild) {
    kubectl rollout restart deployment/case-app -n $ns | Out-Null  # pick up a rebuilt image with the same tag
}
kubectl rollout status deployment/case-app -n $ns --timeout=300s

if ($TunnelToken) {
    Write-Host "==> Cloudflare Tunnel"
    kubectl create secret generic cloudflare-tunnel -n $ns --from-literal=token=$TunnelToken `
        --dry-run=client -o yaml | kubectl apply -f -
    kubectl apply -f "$k8s/50-cloudflared.yaml"
    kubectl rollout status deployment/cloudflared -n $ns --timeout=120s
}

kubectl get pods,svc,hpa -n $ns
Write-Host ""
Write-Host "Local access:  kubectl port-forward -n $ns svc/case-app 8090:80   then open http://localhost:8090"
if ($TunnelToken) { Write-Host "Public access: the hostname you configured for the tunnel in the Cloudflare dashboard" }
