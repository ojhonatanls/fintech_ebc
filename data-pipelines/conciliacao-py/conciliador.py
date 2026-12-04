import csv
import sys

import psycopg2

DB = dict(host="localhost", port=5433, dbname="ebc_core", user="ebc", password="ebc123")


def ler_retorno(caminho):
    itens = []
    with open(caminho, newline="", encoding="utf-8") as f:
        for linha in csv.DictReader(f):
            itens.append({
                "nosso_numero": linha["nosso_numero"].strip(),
                "valor": float(linha["valor"].replace(",", ".")),
                "status": linha["status"].strip().upper(),
            })
    return itens


def buscar_transacoes():
    conn = psycopg2.connect(**DB)
    cur = conn.cursor()
    cur.execute("SELECT nosso_numero, valor, status FROM transacao WHERE nosso_numero IS NOT NULL")
    rows = cur.fetchall()
    conn.close()
    return {r[0]: {"valor": float(r[1]), "status": r[2]} for r in rows}


def comparar(retorno, transacoes):
    divergencias = []
    for item in retorno:
        t = transacoes.get(item["nosso_numero"])
        if t is None:
            divergencias.append((item["nosso_numero"], "NAO_ENCONTRADA"))
        elif t["valor"] != item["valor"]:
            divergencias.append((item["nosso_numero"], "VALOR_DIVERGENTE"))
        elif t["status"] != item["status"]:
            divergencias.append((item["nosso_numero"], "STATUS_DIVERGENTE"))
    return divergencias


def main():
    if len(sys.argv) < 2:
        print("uso: python conciliador.py arquivo_retorno.csv")
        sys.exit(1)

    retorno = ler_retorno(sys.argv[1])
    transacoes = buscar_transacoes()
    divs = comparar(retorno, transacoes)

    with open("divergencias.csv", "w", newline="") as f:
        w = csv.writer(f)
        w.writerow(["nosso_numero", "motivo"])
        w.writerows(divs)

    print(f"{len(retorno)} registros lidos, {len(divs)} divergencias")


if __name__ == "__main__":
    main()
