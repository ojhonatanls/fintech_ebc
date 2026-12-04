import os
import sys

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

from conciliador import comparar


def test_sem_divergencia():
    retorno = [{"nosso_numero": "A1", "valor": 100.0, "status": "CONCLUIDA"}]
    transacoes = {"A1": {"valor": 100.0, "status": "CONCLUIDA"}}
    assert comparar(retorno, transacoes) == []


def test_nao_encontrada():
    retorno = [{"nosso_numero": "B2", "valor": 50.0, "status": "CONCLUIDA"}]
    assert comparar(retorno, {}) == [("B2", "NAO_ENCONTRADA")]


def test_valor_divergente():
    retorno = [{"nosso_numero": "C3", "valor": 80.0, "status": "CONCLUIDA"}]
    transacoes = {"C3": {"valor": 75.0, "status": "CONCLUIDA"}}
    assert comparar(retorno, transacoes) == [("C3", "VALOR_DIVERGENTE")]
