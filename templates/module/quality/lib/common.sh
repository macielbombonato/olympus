# shellcheck shell=bash
# Helpers compartilhados por todos os scripts em quality/ do módulo (source, nunca execute).
# Códigos de saída padrão: 0 = limpo, 1 = achados >= $SEVERITY, 2 = erro de ferramenta/configuração.

QUALITY_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ROOT="$(cd "$QUALITY_ROOT/.." && pwd)"
export ROOT QUALITY_ROOT

# shellcheck source=../versions.env
. "$QUALITY_ROOT/versions.env"

REPORTS_DIR="${QUALITY_REPORTS_DIR:-$QUALITY_ROOT/reports}"
SEVERITY="$(printf '%s' "${SEVERITY:-HIGH}" | tr '[:lower:]' '[:upper:]')"
# shellcheck disable=SC2034
CURL=(curl -sS --noproxy '*')
export REPORTS_DIR SEVERITY

if [ -t 1 ] && [ -z "${NO_COLOR:-}" ]; then
  C_RED=$'\033[31m'; C_GREEN=$'\033[32m'; C_YELLOW=$'\033[33m'; C_BLUE=$'\033[34m'; C_BOLD=$'\033[1m'; C_OFF=$'\033[0m'
else
  C_RED=''; C_GREEN=''; C_YELLOW=''; C_BLUE=''; C_BOLD=''; C_OFF=''
fi

step() { printf '\n%s==> %s%s\n' "$C_BOLD$C_BLUE" "$*" "$C_OFF"; }
info() { printf '    %s\n' "$*"; }
warn() { printf '%sWARN%s %s\n' "$C_YELLOW" "$C_OFF" "$*" >&2; }
err()  { printf '%sERROR%s %s\n' "$C_RED" "$C_OFF" "$*" >&2; }

sev_rank() {
  case "$(printf '%s' "$1" | tr '[:lower:]' '[:upper:]')" in
    CRITICAL) echo 4 ;; HIGH|ERROR) echo 3 ;; MEDIUM|WARNING|MODERATE) echo 2 ;; LOW) echo 1 ;; *) echo 0 ;;
  esac
}

validate_severity() {
  case "$SEVERITY" in CRITICAL|HIGH|MEDIUM|LOW) ;; *) err "SEVERITY deve ser CRITICAL|HIGH|MEDIUM|LOW (recebido '$SEVERITY')"; exit 2 ;; esac
}

severities_at_or_above() {
  local min out="" s
  min=$(sev_rank "$1")
  for s in LOW MEDIUM HIGH CRITICAL; do
    [ "$(sev_rank "$s")" -ge "$min" ] && out="${out:+$out,}$s"
  done
  echo "$out"
}

severity_cvss() {
  case "$1" in CRITICAL) echo 9 ;; HIGH) echo 7 ;; MEDIUM) echo 4 ;; *) echo 0.1 ;; esac
}

report_dir() {
  local d="$REPORTS_DIR/$1"
  mkdir -p "$d"
  echo "$d"
}

load_env_file() {
  local file=$1 line key value
  [ -f "$file" ] || return 0
  while IFS= read -r line || [ -n "$line" ]; do
    case "$line" in ''|'#'*) continue ;; esac
    key=${line%%=*}; value=${line#*=}
    key=${key// /}
    [[ "$key" =~ ^[A-Za-z_][A-Za-z0-9_]*$ ]] || continue
    value=${value%\"}; value=${value#\"}; value=${value%\'}; value=${value#\'}
    [ -n "${!key+x}" ] || export "$key=$value"
  done <"$file"
}

have() { command -v "$1" >/dev/null 2>&1; }
require_cmd() { have "$1" || { err "'$1' é obrigatório e não está instalado"; exit 2; }; }

# Primeiras N linhas da entrada, lendo até o fim. `produtor | head -N` com `set -euo pipefail` aborta o script quando
# o head sai antes: o produtor recebe EPIPE (jq sai com 2, "writing output failed: Broken pipe") ou SIGPIPE.
head_lines() { awk -v n="$1" 'NR <= n'; }
require_docker() {
  have docker || { err "CLI docker não encontrado"; exit 2; }
  docker info >/dev/null 2>&1 || { err "Docker daemon inacessível (Docker Desktop está em execução?)"; exit 2; }
}

record_result() {
  [ -n "${QUALITY_SUMMARY_FILE:-}" ] || return 0
  printf '%s\t%s\t%s\t%s\n' "$1" "$2" "$3" "${4#"$ROOT"/}" >>"$QUALITY_SUMMARY_FILE"
}

finish() {
  local tool=$1 count=$2 report=$3 rc=${4:-0}
  if [ "$count" = "?" ]; then
    record_result "$tool" ERROR "?" "$report"; err "$tool falhou (exit $rc) — veja $report"; exit 2
  elif [ "$count" != "0" ]; then
    record_result "$tool" FAIL "$count" "$report"
    printf '%sFAIL%s %s: %s achado(s) >= %s — %s\n' "$C_RED" "$C_OFF" "$tool" "$count" "$SEVERITY" "$report"; exit 1
  fi
  record_result "$tool" PASS 0 "$report"
  printf '%sPASS%s %s — %s\n' "$C_GREEN" "$C_OFF" "$tool" "$report"; exit 0
}

print_summary() {
  local file=$1 title=${2:-Resumo}
  [ -s "$file" ] || return 0
  printf '\n%s%s (limite: %s)%s\n' "$C_BOLD" "$title" "$SEVERITY" "$C_OFF"
  printf '%-26s %-7s %-9s %s\n' FERRAMENTA STATUS ACHADOS RELATORIO
  printf '%-26s %-7s %-9s %s\n' "--------------------------" "-------" "---------" "---------"
  local tool status count report color
  while IFS=$'\t' read -r tool status count report; do
    case "$status" in PASS) color=$C_GREEN ;; FAIL|ERROR) color=$C_RED ;; *) color=$C_YELLOW ;; esac
    printf '%-26s %s%-7s%s %-9s %s\n' "$tool" "$color" "$status" "$C_OFF" "$count" "$report"
  done <"$file"
}

run_check() {
  local label=$1; shift
  local before after rc=0
  before=$(wc -l <"$QUALITY_SUMMARY_FILE" 2>/dev/null || echo 0)
  "$@" || rc=$?
  after=$(wc -l <"$QUALITY_SUMMARY_FILE" 2>/dev/null || echo 0)
  [ "$after" -gt "$before" ] || record_result "$label" ERROR "?" "exit $rc (veja saída acima)"
  return "$rc"
}

resolve_mvn() {
  if have mvn; then
    # shellcheck disable=SC2034
    MVN=(mvn -B)
  else
    require_docker
    # shellcheck disable=SC2034
    MVN=(docker run --rm --add-host host.docker.internal:host-gateway -v "$ROOT:$ROOT" -w "$ROOT"
         -v olympus-m2:/root/.m2 "$MAVEN_IMAGE" mvn -B)
  fi
}

# Preenche arquivos ignorados pelo Git em uma CÓPIA do diretório Kustomize para validação estática.
stub_kustomize_inputs() {
  local dir=$1 ex src
  for ex in "$dir"/*.example; do [ -f "$ex" ] && [ ! -f "${ex%.example}" ] && cp "$ex" "${ex%.example}"; done
  [ -f "$dir/kustomization.yaml" ] || return 0
  while IFS= read -r src; do
    [ -e "$dir/$src" ] || printf 'placeholder-for-lint\n' >"$dir/$src"
  done < <(sed -nE 's/^[[:space:]]*-[[:space:]]*[A-Za-z0-9_.-]+=([A-Za-z0-9_./-]+\.[A-Za-z0-9]+)[[:space:]]*$/\1/p' \
             "$dir/kustomization.yaml")
  return 0
}
