#!/usr/bin/env python3
"""Which names in the Brazilian data are clearly organizations? Everything else may be a private person and is dropped.

A tax number of a company (CNPJ) is not enough: candidates have one for their campaign, and sole traders have one that
is registered under their own name. So the name has to say it too, with a legal form, or as a bank or a public body.

    python3 samples/real-pairs/tse/organizations.py      # runs the examples below, all of them invented
"""
import re
import unicodedata

ORGANIZATION = re.compile(
    # "SA" alone is no legal form here, it is also the surname Sá
    r"\b(LTDA|LIMITADA|EIRELI|COOPERATIVA|ASSOCIACAO|SINDICATO|FEDERACAO|CONFEDERACAO|FUNDACAO|INSTITUTO|CONDOMINIO|COMPANHIA|"
    r"PARTIDO|DIRETORIO|COMISSAO (PROVISORIA|EXECUTIVA)|BANCO|CAIXA ECONOMICA|PREFEITURA|MUNICIPIO|MINISTERIO|SECRETARIA|TRIBUNAL|"
    r"RECEITA FEDERAL|TESOURO NACIONAL|GOVERNO|UNIVERSIDADE|CAMARA (MUNICIPAL|DOS DEPUTADOS)|DEPARTAMENTO (ESTADUAL|MUNICIPAL|NACIONAL|DE))\b"
    r"|\bS\s?/\s?A\b|\bS\.\s?A\b")
# Numbers of persons, campaigns, professions that work under their own name, and one-person companies
PERSON = re.compile(
    r"\d{8}|\d{3}\.\d{3}|\d{2}\.\d{3}|^ELEICAO|^EL \d|\b(CANDIDAT[OA]|INDIVIDUAL|MEI|ESPOLIO|ADVOGAD[OA]S?|ADVOCACIA|ADV|CARTORIO|TABELIAO|"
    r"JUNIOR|FILHO|FILHA|NETO|SOBRINHO|TABELIONATO|OFICIO|NOTAS|LEILOEIR[OA]|VEREADORA?|DEPUTAD[OA] (FEDERAL|ESTADUAL)|PREFEIT[OA])\b")
# "J EXEMPLO SERVICOS LTDA" and "J. M. EXEMPLO LTDA" are persons with initials, "J M SERVICOS LTDA" is not.
# "EXEMPLO & MODELO LTDA" are the surnames of two partners. So a word of a trade has to follow
INITIALS = re.compile(r"^(?:[A-Z]\b[ .&/-]*(?:E )?)+(?:(?:DA|DE|DO|DOS|DAS) )?([A-Z]{2,})")
PARTNERS = re.compile(r"(?:&| E ) ?([A-Z]+)(?: (?:LTDA|LIMITADA|EIRELI|ME|EPP|S/?S|- ?ME)\b.*)?$")
TRADES = set("""
    SERVICO SERVICOS COMERCIO COMERCIAL INDUSTRIA INDUSTRIAL EVENTOS COMUNICACAO COMUNICACOES TRANSPORTE TRANSPORTES TELECOMUNICACOES TELECOM TURISMO VIAGENS
    CONSULTORIA ASSESSORIA CONTABILIDADE CONTABEIS GRAFICA GRAFICOS EDITORA PUBLICIDADE PROPAGANDA MARKETING PRODUCOES PRODUCAO PRODUTORA INFORMATICA
    TECNOLOGIA SISTEMAS COPIADORAS COPIADORA PAPELARIA CONFECCOES CONSTRUCOES CONSTRUTORA ENGENHARIA IMOVEIS EMPREENDIMENTOS PARTICIPACOES LOCACAO LOCACOES
    LOCADORA HOTEL HOTEIS POSTO COMBUSTIVEIS ALIMENTOS RESTAURANTE SEGURANCA DISTRIBUIDORA REPRESENTACOES ADMINISTRACAO ADMINISTRADORA NEGOCIOS SOLUCOES
    MATERIAIS EQUIPAMENTOS MOVEIS PRESENTES ACESSORIOS LOGISTICA BRINDES IMPRESSAO IMPRESSOES ESGOTO ESGOTOS ESTRATEGIA PESQUISA PESQUISAS PLANEJAMENTO
    """.split())
# A name that begins with a given name is often a person, and a small company with one in its name often belongs to that person
GIVEN_NAMES = set("""
    ABEL ADAO ADELIA ADEMAR ADEMIR ADILSON ADRIANA ADRIANO AGNALDO AILTON ALAN ALBERTO ALDO ALESSANDRA ALESSANDRO ALEX ALEXANDRE ALEXSANDRO ALFREDO
    ALICE ALINE ALISSON ALOISIO ALTAIR ALVARO AMANDA AMAURI ANA ANDERSON ANDRE ANDREA ANDREIA ANDRESSA ANGELA ANGELICA ANGELO ANTONIA ANTONIO
    APARECIDA APARECIDO ARIANE ARMANDO ARNALDO ARTHUR ARTUR AUGUSTO AUREA BARBARA BEATRIZ BENEDITO BERNARDO BIANCA BRENO BRUNA BRUNO CAIO CAMILA
    CARINA CARLA CARLOS CARMEM CARMEN CAROLINA CAROLINE CASSIA CASSIO CATARINA CECILIA CELIA CELIO CELSO CESAR CICERO CINTIA CLARA CLARICE CLAUDEMIR
    CLAUDIA CLAUDINEI CLAUDIO CLEBER CLEIDE CLEITON CLOVIS CRISTIANE CRISTIANO CRISTINA DAIANE DALVA DANIEL DANIELA DANIELE DANIELLE DANILO DARIO DAVI
    DAVID DEBORA DEISE DENILSON DENIS DENISE DIANA DIEGO DIOGO DIRCEU DJALMA DOMINGOS DOUGLAS EDER EDGAR EDILSON EDINALDO EDISON EDIVALDO EDMAR EDMILSON
    EDNA EDNALDO EDSON EDUARDA EDUARDO EDVALDO ELAINE ELCIO ELENICE ELIANA ELIANE ELIAS ELIEL ELIETE ELISA ELISABETE ELISANGELA ELIZABETE ELIZABETH
    ELIZEU ELOISA ELTON ELZA EMANUEL EMERSON EMILIA EMILIO ENIO ERICA ERICK ERIKA ERNANI ERNESTO ESTER EUGENIO EUNICE EVA EVALDO EVANDRO EVERALDO EVERTON
    EZEQUIEL FABIANA FABIANE FABIANO FABIO FABIOLA FABRICIO FATIMA FELIPE FERNANDA FERNANDO FILIPE FLAVIA FLAVIO FRANCIELE FRANCISCA FRANCISCO FREDERICO
    GABRIEL GABRIELA GENI GENIVALDO GENILSON GEOVANA GERALDO GERSON GILBERTO GILMAR GILSON GILVAN GIOVANA GIOVANI GIOVANNA GIOVANNI GISELE GISELLE GIULIA
    GLAUCIA GLORIA GRAZIELA GUILHERME GUSTAVO HAMILTON HEITOR HELENA HELENO HELIO HELOISA HENRIQUE HERBERT HERMES HUGO HUMBERTO IAGO IARA IGOR INACIO INES
    INGRID IOLANDA IRACEMA IRENE IRIS ISAAC ISABEL ISABELA ISABELLA ISAIAS ISMAEL ISRAEL ITALO IVAN IVANETE IVANI IVO IVONE IZABEL JACIRA JACKSON JACQUELINE
    JADER JAIME JAIR JAIRO JANAINA JANDIRA JANE JANETE JAQUELINE JEAN JEFERSON JEFFERSON JESSICA JESUS JOANA JOAO JOAQUIM JOEL JOELMA JOHN JONAS JONATAS
    JONATHAN JORGE JOSE JOSEFA JOSIANE JOSIAS JOSUE JUAREZ JUCELINO JULIA JULIANA JULIANO JULIO JUNIOR JURANDIR JUSSARA KARINA KARINE KARLA KATIA KELLY
    KLEBER LAERCIO LAIS LARISSA LAURA LAURO LAZARO LEANDRO LEIA LEILA LEONARDO LEONEL LEONOR LETICIA LIDIA LIDIANE LIGIA LILIAN LILIANE LINDOMAR LIVIA
    LORENA LOURDES LOURIVAL LUAN LUANA LUCAS LUCELIA LUCIA LUCIANA LUCIANE LUCIANO LUCIENE LUCIO LUIS LUISA LUIZ LUIZA LUZIA MAGNO MANOEL MANUEL MARA
    MARCELA MARCELO MARCIA MARCIO MARCO MARCOS MARCUS MARGARETE MARGARIDA MARIA MARIANA MARIANE MARILDA MARILENE MARILIA MARINA MARIO MARISA MARISTELA
    MARIZA MARLENE MARLI MARLON MARTA MATEUS MATHEUS MAURICIO MAURILIO MAURO MAX MAYARA MICHAEL MICHEL MICHELE MICHELLE MIGUEL MILENA MILTON MIRIAM MIRIAN
    MOACIR MOISES MONICA MURILO NADIA NAIR NATALIA NATHALIA NEIDE NELSON NEUSA NEWTON NILO NILSON NILTON NILZA NOEMI NORMA ODAIR OLGA ORLANDO OSCAR OSMAR
    OSVALDO OSWALDO OTAVIO PABLO PALOMA PAMELA PATRICIA PATRICK PAULA PAULO PEDRO PRISCILA RAFAEL RAFAELA RAIMUNDA RAIMUNDO RAMON RAQUEL RAUL REBECA
    REGIANE REGINA REGINALDO REINALDO RENAN RENATA RENATO RICARDO RITA ROBERTA ROBERTO ROBSON RODRIGO ROGERIO ROMARIO ROMEU ROMULO RONALDO RONAN RONI
    ROSA ROSANA ROSANE ROSANGELA ROSE ROSELI ROSEMARY ROSILENE ROSIMEIRE RUBENS RUI RUTE RUTH SABRINA SAMARA SAMUEL SANDRA SANDRO SARA SARAH SEBASTIANA
    SEBASTIAO SELMA SERGIO SHEILA SHIRLEY SIDNEI SIDNEY SILAS SILVANA SILVANIA SILVIA SILVIO SIMONE SIRLEI SOLANGE SONIA SORAIA STEFANIA STELLA SUELEN SUELI
    SUELY SUZANA TALITA TAMARA TANIA TATIANA TATIANE TELMA TERESA TEREZA TEREZINHA THAIS THALES THIAGO THOMAS TIAGO TOMAS ULISSES VAGNER VALDECI VALDEMAR
    VALDEMIR VALDIR VALERIA VALMIR VALTER VANDERLEI VANDERSON VANESSA VANIA VERA VERONICA VICENTE VICTOR VILMA VINICIUS VITOR VITORIA VIVIAN VIVIANE
    WAGNER WALDEMAR WALDIR WALLACE WALTER WANDERLEY WASHINGTON WELLINGTON WESLEY WILIAM WILLIAM WILLIAN WILSON YAGO YARA YASMIN YURI ZELIA ZENAIDE
    """.split())


LEGAL_FORMS = {"LTDA", "LIMITADA", "EIRELI", "EPP"}


def plain(name):
    """Capitals without accents."""
    text = unicodedata.normalize("NFD", name).encode("ascii", "ignore").decode().upper()
    return " ".join(text.split())


def digits(text):
    return re.sub(r"\D", "", text)


def is_company_number(text):
    """14 digits, and the last two fit: CNPJ."""
    return len(text) == 14 and text.isdigit() and len(set(text)) > 1 and text[12:] == _check(text[:12], 9)


def may_be_a_person_number(text):
    """11 digits, and the last two fit: CPF. Zeros in front may be missing or too many."""
    number = digits(text).lstrip("0")
    if not 9 <= len(number) <= 11:
        return False
    number = number.zfill(11)
    return len(set(number)) > 1 and number[9:] == _check(number[:9], 11)


def _check(number, highest):
    for _ in range(2):
        weights = [2 + i % (highest - 1) for i in range(len(number))][::-1]
        rest = sum(int(digit) * weight for digit, weight in zip(number, weights)) % 11
        number += "0" if rest < 2 else str(11 - rest)
    return number[-2:]


def only_initials_or_partners(text):
    """What comes after the initials, or after the "&" at the end, is no trade: probably a surname."""
    return any(found and found.group(1) not in TRADES for found in (INITIALS.search(text), PARTNERS.search(text)))


def is_organization(name):
    """The name alone shows it."""
    text = plain(name)
    words = _words(name)
    small = LEGAL_FORMS & set(words)
    return bool(ORGANIZATION.search(text)) and not PERSON.search(text) and not GIVEN_NAMES & set(words if small else words[:1]) \
        and not only_initials_or_partners(text)


def only_words_of_persons(name, person_words):
    """Everything before the legal form also occurs in names of persons: "EXEMPLO MODELO DA SILVA LTDA" is one person with
    a company. A joint-stock company (S.A.) is never that.

    @param person_words words that occur in the names of persons in the same data
    """
    text = plain(name)
    left = [word for word in _words(name) if word not in LEGAL_FORMS]
    return not re.search(r"\bS\s?/\s?A\b|\bS\.\s?A\b", text) and all(word in person_words and word not in TRADES for word in left)


def is_short_for(name, full):
    """The other side wrote the full name of the organization, this one is only shorter: "ENERGIA NORTE" and "ENERGIA NORTE S.A."."""
    short, long = _words(name), _words(full)
    return is_organization(full) and bool(short) and not PERSON.search(plain(name)) and not only_initials_or_partners(plain(name)) and not GIVEN_NAMES & set(short) \
        and all(any(other.startswith(word) for other in long) for word in short)


def _words(name):
    return [word for word in re.split(r"[^A-Z0-9]+", plain(name)) if len(word) > 2]


# ── Examples, all of them invented ──────────────────────────────────────

YES = ["PAPELARIA CENTRAL LTDA", "Energia do Norte S.A.", "ÁGUAS DO VALE S/A", "BANCO EXEMPLO", "PREFEITURA MUNICIPAL DE EXEMPLO",
       "GRAFICA MODELO EIRELI", "J E M SERVICOS LTDA", "J & M SERVICOS LTDA", "COMPANHIA DE AGUA E ESGOTO", "COOPERATIVA DE CREDITO MODELO", "PARTIDO EXEMPLO - DIRETORIO ESTADUAL"]
NO = ["JOAO EXEMPLO DA SILVA 12345678909", "MARIA EXEMPLO", "MARIA EXEMPLO ME", "JOSE EXEMPLO LTDA", "PAPELARIA JOSE EXEMPLO LTDA", "ELEICAO 2022 ANA EXEMPLO DEPUTADO FEDERAL",
      "EL 24 ANA EXEMPLO", "EXEMPLO SOCIEDADE INDIVIDUAL DE ADVOCACIA", "PEDRO DE SA", "EXEMPLO SA", "J M EXEMPLO JUNIOR LTDA", "J EXEMPLO SERVICOS LTDA", "L DA SILVA EXEMPLO LTDA", "J. M. EXEMPLO SERVICOS LTDA", "EXEMPLO & MODELO LTDA", "COPIAS EXEMPLO E MODELO LTDA - ME",
      "SILVA EXEMPLO EPP", "12.345.678 ANA EXEMPLO",
      "1 OFICIO DE NOTAS DE EXEMPLO", "", "#NULO#"]


def main():
    wrong = [name for name in YES if not is_organization(name)] + [name for name in NO if is_organization(name)]
    checks = {
        "company number": is_company_number("11222333000181") and not is_company_number("11222333000182") and not is_company_number("12345678909"),
        "person number": may_be_a_person_number("00012345678909") and not may_be_a_person_number("12345678900") and not may_be_a_person_number("4711"),
        "short name": is_short_for("ENERGIA DO NOR", "Energia do Norte S.A.") and not is_short_for("ANA EXEMPLO", "PAPELARIA ANA EXEMPLO LTDA")
                      and not is_short_for("OUTRA", "PAPELARIA CENTRAL LTDA"),
    }
    persons = {"EXEMPLO", "MODELO", "SILVA"}
    checks["words of persons"] = only_words_of_persons("EXEMPLO DA SILVA MODELO LTDA", persons) and not only_words_of_persons("EXEMPLO TINTAS LTDA", persons) \
        and not only_words_of_persons("EXEMPLO SERVICOS LTDA", persons) and not only_words_of_persons("EXEMPLO S.A.", persons)
    wrong += [name for name, right in checks.items() if not right]
    if wrong:
        raise SystemExit(f"WRONG: {wrong}")
    print(f"{len(YES) + len(NO) + len(checks)} examples are right")


if __name__ == "__main__":
    main()
