import re

from app import codes

ALPHABET = "0123456789abcdefghjkmnpqrstvwxyz"


def test_generate_grouped_form():
    code = codes.generate()
    assert re.fullmatch(r"([0-9a-hjkmnp-tv-z]{4}-){6}[0-9a-hjkmnp-tv-z]{2}", code)


def test_generate_is_random():
    assert len({codes.generate() for _ in range(100)}) == 100


def test_generate_last_two_bits_zero():
    # 128 bit in 26 symbols (130 bit): the last symbol carries 2 zero bits.
    for _ in range(50):
        assert ALPHABET.index(codes.generate()[-1]) % 4 == 0


def test_roundtrip():
    for _ in range(50):
        code = codes.generate()
        norm = codes.normalize(code)
        assert norm is not None and len(norm) == 26
        assert codes.format(norm) == code
        assert codes.normalize(norm) == norm


def test_normalize_confusables_case_dashes_whitespace():
    norm = "0123456789abcdefghjkmnpqrs"
    assert codes.normalize(norm) == norm
    messy = " O123-456 7\t89AB-CDEF-GHJK-MNPQ-RS\n"
    assert codes.normalize(messy) == norm
    assert codes.normalize("o" + norm[1:]) == norm
    assert codes.normalize("0I" + norm[2:]) == "01" + norm[2:]
    assert codes.normalize("0L" + norm[2:]) == "01" + norm[2:]
    assert codes.normalize("0l" + norm[2:]) == "01" + norm[2:]


def test_normalize_invalid():
    assert codes.normalize("") is None
    assert codes.normalize("abc") is None
    assert codes.normalize("0" * 25) is None
    assert codes.normalize("0" * 27) is None
    # u is not in the Crockford alphabet
    assert codes.normalize("u" + "0" * 25) is None
    assert codes.normalize("0" * 25 + "!") is None
    assert codes.normalize("0" * 25 + "ä") is None


def test_format_groups():
    assert codes.format("0123456789abcdefghjkmnpqrs") == "0123-4567-89ab-cdef-ghjk-mnpq-rs"


def test_hash_code():
    norm = "0" * 26
    h = codes.hash_code(norm)
    assert re.fullmatch(r"[0-9a-f]{64}", h)
    assert h == codes.hash_code(codes.normalize("0000-0000-0000-0000-0000-0000-00"))
    assert h != codes.hash_code("1" + "0" * 25)
