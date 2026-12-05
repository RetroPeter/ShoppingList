"""Language negotiation for the server privacy notice."""

LANGS = ("de", "en")
DEFAULT_LANG = "en"


def pick_lang(accept_language: str | None) -> str:
    """Best supported language from an Accept-Language header."""
    best, best_q = DEFAULT_LANG, -1.0
    for part in (accept_language or "").split(","):
        tag, *params = part.strip().split(";")
        q = 1.0
        for param in params:
            name, _, value = param.strip().partition("=")
            if name.strip().lower() == "q":
                try:
                    q = float(value)
                except ValueError:
                    q = 0.0
        primary = tag.strip().lower().split("-")[0]
        # q=0 means "not acceptable" (RFC 9110), not "least preferred".
        if primary in LANGS and q > 0 and q > best_q:
            best, best_q = primary, q
    return best
