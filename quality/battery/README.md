# Bateria completa de qualidade e segurança (`quality/battery`)

Executa, de uma vez, tudo o que já existe em `quality/` + ferramentas adicionais, valida os **módulos ativos** na stack em
execução e gera um relatório HTML versionado (v1, v2, …) com comparação entre execuções.

```bash
node quality/battery/run.mjs --label v1                    # executa tudo o que a máquina permite
node quality/battery/run.mjs --label v2 --compare v1       # nova execução + comparativo v1 → v2
node quality/battery/run.mjs --label v2 --only java-tests,rt-headers   # subconjunto (ids ou prefixos)
node quality/battery/run.mjs --report-only --label v2      # só regenera o HTML
```

Saída: `quality/reports/battery/olympus-quality-security-report-<label>.html` e `quality/reports/battery/<label>/` (JSON + logs).

## O que roda

| Grupo | Verificações |
|---|---|
| Qualidade | testes Java (JaCoCo 90%/80%, Checkstyle), typecheck/lint/testes/build do frontend, ShellCheck, SonarQube (Docker) |
| Código e dependências | Gitleaks (árvore + histórico), Semgrep, `npm audit`, OSV (SBOM Maven), Hadolint, IaC, kube-linter (overlays renderizados), SBOM |
| Em execução | cabeçalhos HTTP, smoke de API, Nuclei, Nikto, ZAP (spider + passivo), hardening de containers (Docker) |
| Módulos ativos | os mesmos checks estáticos + contrato Olympus + teste via gateway (JWT, 5xx, isolamento entre tenants) |

Um módulo só é validado se estiver **registrado e `UP`** no registry (a URL base do módulo é comparada com o `OLYMPUS_MODULE_BASE_URL`
do compose de cada repositório `../olympus-*`). Para cada módulo com problema o relatório gera um **prompt pronto para colar** no chat
que mantém aquele módulo.

## Status

`PASS`, `WARN` (achados abaixo de HIGH), `FAIL` (HIGH/CRITICAL), `ERROR` (a ferramenta falhou), `NOT_RUN` (ferramenta/Docker
indisponível) e `BLOCKED` (bloqueada pelo CrowdStrike — **ignorada por decisão do usuário**, nunca conta como falha; o relatório traz o
comando para você rodar por conta própria).

## Credenciais de scan

Os testes autenticados usam `quality/security/runtime/.env` (`OLYMPUS_SCAN_USER` / `OLYMPUS_SCAN_PASSWORD`, gitignored). Nunca são
impressas nem gravadas. O login tem limite de 10 falhas por 5 minutos: a bateria não tenta adivinhar senhas.

## Riscos aceitos

Somente com evidência de que o código afetado não é alcançável e com data de expiração:

- OSV (plataforma): `quality/security/config/osv-scanner.toml`
- Gitleaks: `quality/security/config/gitleaks.toml` (apenas defaults de desenvolvimento publicados e rejeitados em produção)
- kube-linter: `quality/security/config/kube-linter.yaml` (cada exclusão tem justificativa)
- Semgrep: comentário `nosemgrep: <regra> -- <motivo>` ao lado da linha
- Pendência de hardening conhecida: o `frontend` (nginx) ainda roda como root na porta 80 e com filesystem gravável. A troca para `nginxinc/nginx-unprivileged` (porta 8080, uid 101) muda imagem, Compose, Service/Ingress e healthcheck e precisa de build para validar; ficou registrada (kube-linter `run-as-non-root`/`privileged-ports` excluídos com justificativa) e não foi alterada às cegas.

## Requisitos locais (sem Docker)

A bateria usa binários em `.tmp/tools` (gitignored) quando o Docker não está disponível: gitleaks, hadolint, kube-linter, nuclei, syft,
osv-scanner, semgrep, shellcheck, ZAP e Nikto. Com Docker, os scripts de `quality/security/*.sh` continuam sendo o caminho padrão.
