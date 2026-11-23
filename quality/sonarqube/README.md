# SonarQube local (`quality/sonarqube/`)

Executa o **SonarQube Community Build + PostgreSQL** em projeto Compose isolado (`olympus-sonar`, fora da rede `olympus-net`), escutando apenas em `127.0.0.1` por padrão.

## 1. Arquivo `.env` obrigatório (gitignored)

Antes de subir ou rodar qualquer script, copie o modelo e configure suas variáveis:

```bash
cp quality/sonarqube/.env.example quality/sonarqube/.env
```

Edite `quality/sonarqube/.env`:

| Variável | O que preencher | Observação |
| --- | --- | --- |
| `SONAR_ADMIN_PASSWORD` | Senha forte para substituir `admin/admin` (mín. 12 chars com maiúscula, minúscula, dígito e símbolo) | **Obrigatória** para `bootstrap.sh` |
| `SONAR_HOST_PORT` | Porta publicada em `127.0.0.1` (padrão `9000`) | **Se a porta `9000` estiver ocupada na sua máquina, altere aqui (ex.: `SONAR_HOST_PORT=9001`).** Tanto `docker-compose.yml` quanto `bootstrap.sh` e `analyze.sh` leem esta variável automaticamente |
| `SONAR_DB_PASSWORD` | Senha do Postgres exclusivo `sonar-db` | Apenas uso local |

> Tanto `quality/sonarqube/.env` quanto `quality/sonarqube/.token` (gerado no bootstrap com `chmod 600`) estão protegidos no `.gitignore`.

## 2. Subir, inicializar e analisar

```bash
# 1. Subir SonarQube + sonar-db
docker compose -f quality/sonarqube/docker-compose.yml up -d

# 2. Aguardar subir e inicializar projetos (olympus, olympus-frontend), .token e Quality Gate (90%)
quality/sonarqube/bootstrap.sh

# 3. Rodar mvn verify + vitest coverage e enviar relatórios ao SonarQube
quality/sonarqube/analyze.sh
```

### Opções úteis de `analyze.sh`

```bash
quality/sonarqube/analyze.sh --java-only --skip-build --wait    # reusa target/jacoco e falha se reprovar no gate
quality/sonarqube/analyze.sh --frontend-only                     # analisa apenas o frontend TypeScript
quality/sonarqube/analyze.sh --module ../olympus-billing         # analisa também um módulo externo neste SonarQube
quality/sonarqube/analyze.sh --strict-coverage                   # mantém a falha do JaCoCo Maven além do SonarQube
```

> Em sistemas Linux, se o Elasticsearch falhar na inicialização, ajuste `sudo sysctl -w vm.max_map_count=524288`. No Docker Desktop (macOS/Windows) já vem configurado.
