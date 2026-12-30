# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

import csv
import os
import sys
from contextlib import closing
from decimal import Decimal, InvalidOperation

import psycopg2

VALOR_ZERO = Decimal("0")
VALOR_CENTAVO = Decimal("0.01")
TAMANHO_LOTE_LEITURA = 1000


def _valor_monetario(valor, numero_linha=None):
    campo = "valor" if numero_linha is None else f"valor na linha {numero_linha}"
    if valor is None or not str(valor).strip():
        raise ValueError(f"{campo} obrigatorio")
    try:
        valor_decimal = Decimal(str(valor).strip().replace(",", "."))
        if not valor_decimal.is_finite():
            raise InvalidOperation
        valor_centavos = valor_decimal.quantize(VALOR_CENTAVO)
    except (InvalidOperation, ValueError) as exc:
        raise ValueError(f"{campo} invalido") from exc
    if valor_decimal != valor_centavos:
        raise ValueError(f"{campo} deve ter no maximo duas casas decimais")
    return valor_centavos


def ler_retorno(caminho):
    itens = []
    with open(caminho, newline="", encoding="utf-8") as f:
        leitor = csv.DictReader(f)
        campos_obrigatorios = {"nosso_numero", "valor", "status"}
        if leitor.fieldnames is None or not campos_obrigatorios.issubset(leitor.fieldnames):
            raise ValueError("CSV deve conter as colunas nosso_numero, valor e status")

        for numero_linha, linha in enumerate(leitor, start=2):
            if None in linha:
                raise ValueError(f"Quantidade de campos invalida na linha {numero_linha}")
            nosso_numero = (linha.get("nosso_numero") or "").strip()
            status = (linha.get("status") or "").strip().upper()
            if not nosso_numero or not status:
                raise ValueError(f"Nosso numero e status obrigatorios na linha {numero_linha}")
            itens.append({
                "nosso_numero": nosso_numero,
                "valor": _valor_monetario(linha.get("valor"), numero_linha),
                "status": status,
            })
    return itens


def buscar_transacoes():
    configuracao = {
        "host": os.getenv("DB_HOST", "localhost"),
        "port": int(os.getenv("DB_PORT", "5433")),
        "dbname": os.getenv("DB_NAME", "ebc_core"),
        "user": os.getenv("DB_USER", "ebc"),
        "password": os.getenv("DB_PASSWORD", "ebc123"),
    }
    transacoes = {}
    with closing(psycopg2.connect(**configuracao)) as conexao:
        with conexao.cursor() as cursor:
            cursor.execute(
                "SELECT nosso_numero, valor, status "
                "FROM transacao WHERE nosso_numero IS NOT NULL"
            )
            while True:
                linhas = cursor.fetchmany(TAMANHO_LOTE_LEITURA)
                if not linhas:
                    break
                for nosso_numero, valor, status in linhas:
                    registro = {
                        "valor": _valor_monetario(valor),
                        "status": (status or "").strip().upper(),
                    }
                    transacoes.setdefault(nosso_numero, []).append(registro)
    return transacoes


def comparar(retorno, transacoes):
    divergencias = []
    identificadores_vistos = set()
    for item in retorno:
        if not isinstance(item, dict):
            raise ValueError("Registro de retorno invalido")
        nosso_numero = item.get("nosso_numero")
        if not isinstance(nosso_numero, str) or not nosso_numero.strip():
            raise ValueError("Nosso numero obrigatorio no retorno")
        nosso_numero = nosso_numero.strip()
        valor_retorno = _valor_monetario(item.get("valor"))
        status_retorno = item.get("status")
        if not isinstance(status_retorno, str) or not status_retorno.strip():
            raise ValueError(f"Status obrigatorio para nosso numero {nosso_numero}")
        status_retorno = status_retorno.strip().upper()

        if nosso_numero in identificadores_vistos:
            divergencias.append((nosso_numero, "DUPLICADO_NO_RETORNO"))
            continue
        identificadores_vistos.add(nosso_numero)

        registros = transacoes.get(nosso_numero)
        if registros is None:
            divergencias.append((nosso_numero, "NAO_ENCONTRADA"))
            continue
        if isinstance(registros, dict):
            registros = [registros]
        if len(registros) != 1:
            divergencias.append((nosso_numero, "DUPLICADO_NO_LEDGER"))
            continue

        registro = registros[0]
        valor_ledger = _valor_monetario(registro.get("valor"))
        if valor_ledger != valor_retorno:
            divergencias.append((nosso_numero, "VALOR_DIVERGENTE"))
        elif str(registro.get("status") or "").strip().upper() != status_retorno:
            divergencias.append((nosso_numero, "STATUS_DIVERGENTE"))
    return divergencias


def main():
    if len(sys.argv) != 2:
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
