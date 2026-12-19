#!/bin/sh
# Guarda na release `fonte-inmetro` os XMLs que vieram do site do INMETRO.
#
# Uso: sh tools/guardar_inmetro.sh [cache]
#
# Lê `<cache>/inmetro.meta.json`, escrito por fetch_inmetro.py, e sobe só as UFs
# que vieram do site nesta rodada. Também anota a data de cada uma e as UFs para
# as quais o site respondeu sem arquivo (hoje, só o DF). O workflow de dados
# roda este script no fim; como o PSIE não aceita conexões do GitHub Actions,
# a cópia também se renova à mão, de uma máquina que o site aceite:
#
#   python3 tools/fetch_inmetro.py --cache cache --forcar
#   sh tools/guardar_inmetro.sh cache
set -eu

cache=${1:-cache}
ufs=$(python3 -c "import json, sys; print(' '.join(json.load(open(sys.argv[1], encoding='utf-8'))['ao_vivo']))" "$cache/inmetro.meta.json")
if [ -z "$ufs" ]; then
  echo "Nenhuma UF veio do site do INMETRO; nada a atualizar."
  exit 0
fi

gh release view fonte-inmetro >/dev/null 2>&1 || gh release create fonte-inmetro \
  --latest=false \
  --title "Arquivos do INMETRO (cópia de reserva)" \
  --notes "Último XML de medidores de cada UF baixado do PSIE/INMETRO. O workflow de dados usa esta cópia quando o site não responde."

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
gh release download fonte-inmetro -p inmetro.meta.json -D "$tmp" 2>/dev/null || true

python3 - "$cache/inmetro.meta.json" "$tmp/inmetro.meta.json" <<'PY'
import datetime, json, pathlib, sys
rodada = json.loads(pathlib.Path(sys.argv[1]).read_text("utf-8"))
p = pathlib.Path(sys.argv[2])
meta = json.loads(p.read_text("utf-8")) if p.exists() else {}
carimbos = meta.setdefault("carimbos", {})
hoje = datetime.datetime.now(datetime.timezone.utc).date().isoformat()
for uf in rodada["ao_vivo"]:
    carimbos[uf] = hoje
sem = set(meta.get("sem_arquivo", [])) | set(rodada["faltando"])
meta["sem_arquivo"] = sorted(sem - set(rodada["ao_vivo"]))
p.write_text(json.dumps(meta, ensure_ascii=False, sort_keys=True), "utf-8")
PY

arquivos=""
for uf in $ufs; do arquivos="$arquivos $cache/inmetro/$uf.xml"; done
# shellcheck disable=SC2086  # a lista de arquivos é separada por espaço de propósito
gh release upload fonte-inmetro $arquivos "$tmp/inmetro.meta.json" --clobber
echo "Cópia do INMETRO atualizada: $ufs"
