# Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
# SPDX-License-Identifier: AGPL-3.0-only

import os
import sys
from decimal import Decimal

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

import pytest

from conciliador import comparar, ler_retorno


def test_sem_divergencia():
    retorno = [{"nosso_numero": "A1", "valor": Decimal("100.00"), "status": "CONCLUIDA"}]
    transacoes = {"A1": [{"valor": Decimal("100.0"), "status": "CONCLUIDA"}]}
    assert comparar(retorno, transacoes) == []


def test_nao_encontrada():
    retorno = [{"nosso_numero": "B2", "valor": Decimal("50.00"), "status": "CONCLUIDA"}]
    assert comparar(retorno, {}) == [("B2", "NAO_ENCONTRADA")]


def test_valor_divergente():
    retorno = [{"nosso_numero": "C3", "valor": Decimal("80.00"), "status": "CONCLUIDA"}]
    transacoes = {"C3": {"valor": Decimal("75.00"), "status": "CONCLUIDA"}}
    assert comparar(retorno, transacoes) == [("C3", "VALOR_DIVERGENTE")]


def test_compara_centavos_sem_conversao_binaria():
    retorno = [{"nosso_numero": "D4", "valor": "0,30", "status": "concluida"}]
    transacoes = {"D4": [{"valor": Decimal("0.300"), "status": "CONCLUIDA"}]}

    assert comparar(retorno, transacoes) == []


def test_detecta_identificadores_duplicados_nos_dois_lados():
    retorno = [
        {"nosso_numero": "E5", "valor": Decimal("10.00"), "status": "CONCLUIDA"},
        {"nosso_numero": "E5", "valor": Decimal("10.00"), "status": "CONCLUIDA"},
        {"nosso_numero": "F6", "valor": Decimal("20.00"), "status": "CONCLUIDA"},
    ]
    transacoes = {
        "E5": [{"valor": Decimal("10.00"), "status": "CONCLUIDA"}],
        "F6": [
            {"valor": Decimal("20.00"), "status": "CONCLUIDA"},
            {"valor": Decimal("20.00"), "status": "CONCLUIDA"},
        ],
    }

    assert comparar(retorno, transacoes) == [
        ("E5", "DUPLICADO_NO_RETORNO"),
        ("F6", "DUPLICADO_NO_LEDGER"),
    ]


@pytest.mark.parametrize("valor", ["NaN", "Infinity", "1.001", "", "abc"])
def test_rejeita_valores_monetarios_invalidos(valor):
    with pytest.raises(ValueError):
        comparar(
            [{"nosso_numero": "G7", "valor": valor, "status": "CONCLUIDA"}],
            {},
        )


def test_ler_retorno_preserva_decimal_com_virgula(tmp_path):
    arquivo = tmp_path / "retorno.csv"
    arquivo.write_text(
        'nosso_numero,valor,status\nH8,"1234,56",concluida\n',
        encoding="utf-8",
    )

    assert ler_retorno(arquivo) == [
        {"nosso_numero": "H8", "valor": Decimal("1234.56"), "status": "CONCLUIDA"}
    ]


def test_ler_retorno_rejeita_colunas_ausentes(tmp_path):
    arquivo = tmp_path / "retorno.csv"
    arquivo.write_text("nosso_numero,valor\nH8,1.00\n", encoding="utf-8")

    with pytest.raises(ValueError, match="colunas"):
        ler_retorno(arquivo)


def test_compara_lote_extenso_sem_perder_registros():
    quantidade = 50_000
    retorno = [
        {"nosso_numero": f"EBC-{indice:06d}", "valor": Decimal("0.10"), "status": "LIQUIDADA"}
        for indice in range(quantidade)
    ]
    transacoes = {
        item["nosso_numero"]: [{"valor": Decimal("0.10"), "status": "LIQUIDADA"}]
        for item in retorno
    }

    assert comparar(retorno, transacoes) == []
