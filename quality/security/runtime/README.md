# Segurança Run-time / DAST (`quality/security/runtime/`)

Executa validações dinâmicas contra a pilha **local** em execução (`http://localhost:3000` e `http://localhost:8088`).

> **Regra de segurança:** nunca aponte estes scripts para ambientes externos ou compartilhados. `--full` e `--pentest` enviam cargas de ataque reais e travam automaticamente para qualquer host que não seja local/Docker.

## 1. Arquivo `.env` obrigatório (gitignored)

```bash
cp quality/security/runtime/.env.example quality/security/runtime/.env
```

Preencha em `quality/security/runtime/.env` (não versionado):
- `FRONTEND_URL=http://localhost:3000` e `GATEWAY_URL=http://localhost:8088`
- `OLYMPUS_SCAN_USER` e `OLYMPUS_SCAN_PASSWORD` (usuário local da pilha de testes; para scans `--full` longos, suba a pilha com `OLYMPUS_ACCESS_TOKEN_TTL=PT2H`)

## 2. Comandos de execução

```bash
# Suba a pilha principal primeiro na raiz
docker compose up -d --build

# Baseline (padrão: headers, api-smoke, containers, ZAP passivo, Nuclei seguro, Nikto)
quality/security/runtime/run.sh

# Apenas verificações rápidas (sem containers ZAP/Nuclei/Nikto)
quality/security/runtime/run.sh --only headers,api-smoke

# Scan ativo do ZAP (gateway OpenAPI + SPA)
quality/security/runtime/run.sh --full

# Pentest local (ffuf + sqlmap — exige --i-own-this-target)
quality/security/runtime/run.sh --pentest --i-own-this-target
```

| Script | O que valida |
| --- | --- |
| `headers-check.sh` | CSP, `X-Frame-Options: SAMEORIGIN`, `nosniff`, `Referrer-Policy`, ausência de reflexão CORS e restrição do Actuator |
| `api-smoke.sh` | Bloqueio de `/internal/**` (mesmo com chave forjada), rejeição de JWT inválido/`alg=none`, autorização e isolamento entre tenants |
| `containers.sh` | Inspeciona containers em execução (`privileged`, capabilities, `docker.sock`, portas inesperadas) |
| `zap.sh` / `nuclei.sh` / `nikto.sh` / `pentest.sh` | Scanners containerizados rodando via `quality/security/runtime/docker-compose.yml` |
