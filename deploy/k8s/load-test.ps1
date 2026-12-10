<#
.SYNOPSIS
  Generates CPU load inside the cluster so the HorizontalPodAutoscaler scales case-app to 3 pods.
  Watch with:  kubectl get hpa,pods -n case-mgmt -w        Stop with:  ./load-test.ps1 -Stop
#>
param([int]$Workers = 6, [switch]$Stop)
$ns = "case-mgmt"
if ($Stop) { kubectl delete deployment load-generator -n $ns --ignore-not-found; return }
kubectl create deployment load-generator -n $ns --image=busybox:1.36 --replicas=$Workers `
    -- sh -c "while true; do wget -q -O /dev/null http://case-app/login; wget -q -O /dev/null http://case-app/css/app.css; done"
Write-Host "Load started with $Workers workers. Scaling usually begins within 1-2 minutes."
