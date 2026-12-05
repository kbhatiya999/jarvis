# Cloud setup (for contributors)

Jarvis uses two **free** cloud accounts, plus **ngrok** for local testing. This guide walks a new
contributor through creating them and wiring them into `fnox.local.toml`. All have a generous free tier and
**need no card**.

| Account | What it does | Values it fills (in `fnox.local.toml`) |
|---|---|---|
| **Cloudflare** | Deploys the bridge (`bridge/`) to Workers; **Workers AI** serves our `bge-m3` embeddings | `CLOUDFLARE_API_TOKEN`, `CLOUDFLARE_ACCOUNT_ID`, `BRIDGE_URL` |
| **SurrealDB Cloud** (Earth Free) | The person-model store — SurrealDB's **Agent Memory** (graph + vector + keyword recall) | `SURREAL_URL`, `SURREAL_TOKEN`, (`SURREAL_NS`, `SURREAL_DB`) |
| **ngrok** (optional, dev only) | A stable public https address for the **local** bridge, so the real Gemini app can reach it while you develop | `NGROK_AUTHTOKEN`, `NGROK_DOMAIN` |

> **Secrets rule:** every real token/key goes **only** in `fnox.local.toml` (gitignored). Never commit one.
> The screenshots below are from one contributor's accounts — your IDs, endpoints and keys will differ.

---

## 1. Cloudflare

### 1.1 Create a free account
Go to **<https://dash.cloudflare.com/sign-up>**. Continue with Google / GitHub / Apple or email + password,
clear the **"Verify you are human"** check, and accept the terms.

![Cloudflare sign-up](images/cloud-setup/cloudflare-01-signup.jpg)

You land on the dashboard:

![Cloudflare dashboard](images/cloud-setup/cloudflare-02-dashboard.jpg)

### 1.2 Create the deploy token
The guided task does the token handling for you (hidden input, auto-detects your account + a `workers.dev`
name) — run it and follow the prompts:

```bash
mise run tilt:bridge-setup
```

When it asks for a token, create one in the dashboard: **Profile → API Tokens → Create token**.

![API Tokens page](images/cloud-setup/cloudflare-03-api-tokens.jpg)
![Create token](images/cloud-setup/cloudflare-04-create-token.jpg)

Pick the **Edit Cloudflare Workers** policy, set **Account Resources** to your account, continue to the
summary, **Create Token**, and copy it (it's shown once). Paste it into the `tilt:bridge-setup` prompt — it
saves `CLOUDFLARE_API_TOKEN` + `CLOUDFLARE_ACCOUNT_ID` to `fnox.local.toml`.

![Edit Cloudflare Workers policy](images/cloud-setup/cloudflare-05-workers-policy.jpg)

### 1.3 Deploy the bridge
```bash
mise run tilt:bridge-deploy
```
Runs the tests, deploys to Workers, prints the `https://…workers.dev` address, and saves it as `BRIDGE_URL`
for app builds. (No tunnel needed — you test against this live URL.)

---

## 2. SurrealDB Cloud (Earth Free)

### 2.1 Create the account + instance
Open **<https://surrealdb.com/cloud>** → **Start free** (or go straight to <https://app.surrealdb.com>).

![SurrealDB Cloud landing](images/cloud-setup/surreal-01-landing.jpg)

Sign in (Google / GitHub / Microsoft / email):

![SurrealDB login](images/cloud-setup/surreal-02-login.jpg)

Finish onboarding: accept the terms, then at **"What are you looking for?"** choose **Agent Memory**.

![Choose Agent Memory](images/cloud-setup/surreal-03-use-case.jpg)

Name your organisation (team invites optional):

![Organisation](images/cloud-setup/surreal-04-organisation.jpg)

At **Deploy**, give the context a name (e.g. `jarvis`); the default region is fine. **Earth (Free)** is the
default tier. Click **Finish** — it provisions in about a second.

![Deploy the context](images/cloud-setup/surreal-05-deploy.jpg)

### 2.2 Store the connection endpoint
On the context dashboard, the **URL** is your endpoint (e.g. `https://<id>.<region>.surreal.cloud`). Save it:

```bash
printf %s 'https://<your-endpoint>' | scripts/fnox-local-set.sh SURREAL_URL
```

### 2.3 Create an API key (your auth secret)
Open the context → **API keys → Create key**. Name it and create it, then **copy the secret — it is shown
only once.**

![API keys](images/cloud-setup/surreal-06-api-keys.jpg)

Store it (never commit it):

```bash
printf %s '<paste-your-key>' | scripts/fnox-local-set.sh SURREAL_TOKEN
```

`SURREAL_NS` / `SURREAL_DB` default to `jarvis` / `person` (in `fnox.toml`); override them in
`fnox.local.toml` only if you used different names.

---

## 3. ngrok (optional — local bridge testing)

You only need this to point the **real Gemini app** at the bridge running on your own machine
(`mise run tilt:bridge-dev`). To test the *deployed* bridge instead, skip ngrok and use the `BRIDGE_URL`
from `tilt:bridge-deploy`. ngrok gives one **permanent** address, so the URL you paste into Gemini stays the
same every run — unlike the old throwaway tunnel.

### 3.1 Create a free account
Open **<https://dashboard.ngrok.com/signup>**. Sign up with Google / GitHub / email, accept the terms, and
**verify your email** (ngrok asks for this even after Google sign-in — open the link it emails you). You land
on the dashboard.

### 3.2 Save your authtoken (secret)
Open **<https://dashboard.ngrok.com/get-started/your-authtoken>**. Click **Show authtoken**, copy it, and
store it (never commit it):

![Your Authtoken](images/cloud-setup/ngrok-01-authtoken.jpg)

```bash
printf %s '<paste-your-authtoken>' | scripts/fnox-local-set.sh NGROK_AUTHTOKEN
```

The tunnel reads `NGROK_AUTHTOKEN` from the environment (fnox provides it), so the token never appears on a
command line.

### 3.3 Save your static domain
Open **<https://dashboard.ngrok.com/domains>**. Every free account gets one **dev domain**
(e.g. `something.ngrok-free.app`) at no endpoint-hour cost — it's created for you. Copy that hostname and
store it:

![Domains](images/cloud-setup/ngrok-02-domains.jpg)

```bash
printf %s '<your-name>.ngrok-free.app' | scripts/fnox-local-set.sh NGROK_DOMAIN
```

### 3.4 Run the tunnel
```bash
mise run tilt:bridge-dev     # the bridge on http://localhost:8787
mise run tilt:bridge-tunnel  # ngrok, on your static domain
```
It prints `Public address: https://<your-name>.ngrok-free.app`. Put that in **Jarvis › Connect Gemini ›
Bridge address**, then copy the link from there into Gemini. Both keep running in Tilt
(<http://localhost:10350>); stop them there or with `mise run tilt:down`.

---

## Free-tier notes
- **Cloudflare:** Workers (100k requests/day, always-on, HTTPS) + Workers AI free allowance (the `bge-m3`
  multilingual embeddings). No card.
- **SurrealDB Earth Free:** ~10 GB, serverless on the Cloudflare network, scales to zero when idle and
  **keeps your data**. No card.
- **ngrok free:** one permanent dev domain, 1 online tunnel at a time — enough for local bridge testing. No
  card.

## Everything in `fnox.local.toml`
`CLOUDFLARE_API_TOKEN` (secret), `CLOUDFLARE_ACCOUNT_ID`, `BRIDGE_URL`, `SURREAL_URL`, `SURREAL_TOKEN`
(secret), `SURREAL_NS`, `SURREAL_DB`, `NGROK_AUTHTOKEN` (secret), `NGROK_DOMAIN`. The file is gitignored;
the non-secret defaults live in `fnox.toml`.
