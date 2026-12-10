<#
.SYNOPSIS
  Publishes rules/*.drl to the cluster. Kubernetes refreshes the mounted files in every pod (up to ~1 minute)
  and each pod hot-reloads them. No image build, no restart.
#>
$ErrorActionPreference = "Stop"
$root = Resolve-Path "$PSScriptRoot/../.."
kubectl create configmap case-rules -n case-mgmt --from-file="$root/rules" --dry-run=client -o yaml | kubectl apply -f -
Write-Host "Rules ConfigMap updated. Check the Rules page in about a minute."
