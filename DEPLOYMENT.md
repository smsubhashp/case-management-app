# Deployment: Docker, Kubernetes (1–3 pods) and Cloudflare

```
Internet ──HTTPS──► Cloudflare edge ──(outbound tunnel)──► cloudflared pods ──► Service case-app ──► case-app pods (1..3, HPA)
                                                                                                      │
                                                    rules ConfigMap (hot reload)  shared PVC (users.csv) │  PostgreSQL
```

* **Cloudflare Tunnel** exposes the app without a public IP, load balancer or open firewall port. Cloudflare terminates
  HTTPS on your hostname, for example `https://cases.example.com`.
* **HorizontalPodAutoscaler** runs 1 pod normally and scales to **3** when average CPU goes above 60 %.
  It scales back down after 5 minutes of low load.
* All pods share **PostgreSQL**, which holds:
  * cases, documents and audit
  * jBPM process instances and user tasks
  * **login sessions**, so a user can land on any pod
* Background recovery jobs take a database lock, so only one pod runs them at a time.
* The rule files `rules/*.drl` are mounted from a **ConfigMap**. Updating it hot-reloads rules in every pod without a restart.

---

## 1. Prerequisites

| Need | For |
|---|---|
| Docker Desktop (or Docker Engine) with **≥ 6 GB RAM** for the VM | Image build, compose, local Kubernetes |
| A Kubernetes cluster + `kubectl` | Pods and autoscaling. Locally: Docker Desktop → *Settings → Kubernetes → Enable Kubernetes* |
| **metrics-server** in the cluster | The HPA reads CPU from it (see step 3.1) |
| A **Cloudflare account** with your **domain added to Cloudflare** | A permanent public URL (step 4) |

The image build runs Maven inside Docker, so you don't need Java or Maven on the machine that builds the image.

---

## 2. Docker only (no Kubernetes)

Runs PostgreSQL, **3 app instances** behind an nginx load balancer, and an optional Cloudflare tunnel.
Docker Compose cannot autoscale: it always runs 3 instances. Use Kubernetes (section 3) for automatic 1→3 scaling.

```powershell
cd case-management-app
copy .env.example .env        # then edit .env: set POSTGRES_PASSWORD and APP_SEED_PASSWORD
```
```powershell
docker compose up -d --build
```
Open **http://localhost:8090**. Each response carries an `X-Served-By` header that shows which instance answered.

| Command | Purpose |
|---|---|
| `docker compose ps` | Instances and health |
| `docker compose logs -f app` | Logs |
| edit `rules/*.drl` | Hot reload in all instances (the folder is mounted) |
| `docker compose --profile tunnel up -d` | Also start Cloudflare Tunnel (put `CLOUDFLARE_TUNNEL_TOKEN` in `.env`, point the hostname to `http://lb:80`) |
| `docker compose down` | Stop (data kept in volumes); add `-v` to delete data too |

---

## 3. Kubernetes with autoscaling (1 → 3 pods)

### 3.1 One-time cluster setup: metrics-server
Docker Desktop and kind clusters don't include it.
```powershell
kubectl apply -f https://github.com/kubernetes-sigs/metrics-server/releases/latest/download/components.yaml
```
Docker Desktop and kind use self-signed kubelet certificates, so allow them:
```powershell
kubectl patch deployment metrics-server -n kube-system --type=json -p '[{\"op\":\"add\",\"path\":\"/spec/template/spec/containers/0/args/-\",\"value\":\"--kubelet-insecure-tls\"}]'
```
Check it works. It should list CPU/memory after about a minute:
```powershell
kubectl top nodes
```

### 3.2 Deploy
```powershell
cd case-management-app
./deploy/k8s/deploy.ps1 -SeedPassword 'Choose-A-Strong-Pass-1!'
```
The script:
1. builds the image
2. creates the namespace `case-mgmt`
3. creates the secrets: a generated DB password and your seed password
4. creates the rules ConfigMap
5. deploys PostgreSQL, the app, the Service and the HPA, and waits until they are ready

> On a remote cluster (EKS/AKS/GKE), push the image to a registry first:
> `docker tag case-management-app:1.0.0 <registry>/case-management-app:1.0.0; docker push ...`.
> Then set that image in `30-app.yaml`, and run `deploy.ps1 -SkipBuild`.

Open it locally:
```powershell
kubectl port-forward -n case-mgmt svc/case-app 8090:80
```
Then go to http://localhost:8090.

### 3.3 Watch it scale to 3
```powershell
kubectl get hpa,pods -n case-mgmt -w
```
In a second terminal:
```powershell
./deploy/k8s/load-test.ps1
```
Within 1–2 minutes CPU passes 60 % and the HPA asks for **3** pods. A new pod needs about 2–4 minutes to start
(Spring + jBPM + Drools on a busy node) before it receives traffic. Stop the load:
```powershell
./deploy/k8s/load-test.ps1 -Stop
```
About 5 minutes later the HPA scales back to 1.

To change the limits, edit `deploy/k8s/40-hpa.yaml`:
* `minReplicas` / `maxReplicas`
* `averageUtilization`
* the scale-down window

Then apply it:
```powershell
kubectl apply -f deploy/k8s/40-hpa.yaml
```

### 3.4 Change rules in the cluster (no restart)
Edit `rules/*.drl`, then run:
```powershell
./deploy/k8s/update-rules.ps1
```
Kubernetes refreshes the mounted files in every pod within about a minute, and each pod recompiles the rules.
Check the **Rules** page. If a file doesn't compile, the pods keep the previous rules and show the error.

### 3.5 Update the application
After code or BPMN changes:
```powershell
./deploy/k8s/deploy.ps1 -SeedPassword '<same as before>'
```
It rebuilds the image and does a rolling restart with no downtime (`maxUnavailable: 0`).

---

## 4. Expose through Cloudflare (permanent URL)

1. Cloudflare dashboard → **Zero Trust → Networks → Tunnels → Create a tunnel** → type **Cloudflared** → name it
   (e.g. `case-management`).
2. On the *Install connector* page, copy the **token**. It is the long string after `--token`. Don't install anything
   on your PC; the cluster runs the connector.
3. **Public Hostname** tab → *Add a public hostname*:
   * Subdomain `cases`, Domain `example.com` (your domain on Cloudflare)
   * Service type **HTTP**, URL **`case-app.case-mgmt.svc.cluster.local:80`**
     (Docker compose instead: `lb:80`)
4. Deploy with the token:
   ```powershell
   ./deploy/k8s/deploy.ps1 -SeedPassword '<same as before>' -TunnelToken '<token>'
   ```
5. Open **https://cases.example.com**. Cloudflare provides the HTTPS certificate and DNS record.

**Recommended for a public URL:**
* **Cloudflare Access.** In Zero Trust → Access → Applications → *Self-hosted*, protect `cases.example.com` with your
  identity provider or one-time e-mail PIN. Only allowed people then reach the login page.
* **Change the passwords.** Sign in as `sysadmin` and change every demo user's password, or delete the demo users and create real ones.
* Session cookies are marked `Secure`, and the app honours Cloudflare's `X-Forwarded-*` headers for redirects.

### Quick test URL without a domain (temporary)
`cloudflared` can expose a local port on a random `https://<words>.trycloudflare.com` URL. No account is needed.
The URL is **public to anyone who has it**, so set strong passwords first:
```powershell
kubectl port-forward -n case-mgmt svc/case-app 8090:80
```
```powershell
cloudflared tunnel --url http://localhost:8090
```
Stop with `Ctrl+C`. The URL changes every time. Use section 4 for a permanent one.

---

## 5. Operations

| Task | Command |
|---|---|
| Status | `kubectl get pods,svc,hpa -n case-mgmt` |
| App logs (all pods) | `kubectl logs -n case-mgmt -l app=case-app -f --max-log-requests 5` |
| Tunnel logs | `kubectl logs -n case-mgmt -l app=cloudflared` |
| Restart app | `kubectl rollout restart deployment/case-app -n case-mgmt` |
| Back up database | `kubectl exec -n case-mgmt postgres-0 -- pg_dump -U caseapp casedb > backup.sql` |
| Remove everything | `kubectl delete namespace case-mgmt` (deletes data too) |

## 6. Notes and limits

* **Shared files:** `users.csv` and the simulated archive output live on a shared volume (`case-app-data`).
  * Single-node clusters (Docker Desktop, minikube, kind) need nothing extra.
  * On multi-node clusters, set a **ReadWriteMany** storage class in `20-app-config.yaml` (EFS, Azure Files, Filestore, NFS).
* **Users CSV:** two administrators saving users at the same moment on different pods could overwrite each other's change.
  The last save wins, so make user changes from one place at a time.
* **First start:** the first pod creates the database tables, so start with 1 replica. The HPA does this by default.
* **Pod count:** `30-app.yaml` has no `replicas:` field on purpose. The HPA owns the count, so re-applying the
  manifest under load doesn't drop pods.
* **Memory and CPU on a laptop:** each app pod requests 512 MB (limit 900 MB).
  * 3 pods + PostgreSQL + Kubernetes need about 3 GB. Docker Desktop on WSL2 gets **half the PC's RAM** by default
    (3.9 GB on an 8 GB PC), so other running containers can starve the node. Health checks then time out and pods restart.
  * For a smooth local test, stop other Docker projects, or give WSL more memory. Create `%USERPROFILE%\.wslconfig`:
    ```ini
    [wsl2]
    memory=6GB
    ```
    Then run `wsl --shutdown` and restart Docker Desktop.
  * On a real cluster, use nodes with ≥ 4 GB free per node.
* **Timers:** BPMN timers (archive retry) are kept in the pod that set them. If that pod is removed while a case
  is waiting, another pod's recovery job re-triggers the archive step within about a minute.
