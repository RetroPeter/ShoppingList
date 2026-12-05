import pytest

from app.emojis import emoji_for


@pytest.mark.parametrize("text, emoji", [
    ("Beer", "🍺"),
    ("Bananas", "🍌"),
    ("Milk", "🥛"),
    ("Cheese", "🧀"),
    ("Eggs", "🥚"),
    ("Strawberries", "🍓"),
    ("Peanut butter", "🥜"),
    ("Toilet paper", "🧻"),
    ("Red onions", "🧅"),
    ("Cherry tomatoes", "🍅"),
    ("Greek yogurt", "🥛"),
    ("Chese", "🧀"),
    ("Strawbery", "🍓"),
])
def test_english_words(text, emoji):
    assert emoji_for(text) == emoji


@pytest.mark.parametrize("text, emoji", [
    # German still wins its own words, stems and compounds.
    ("Bier", "🍺"),
    ("Beeren", "🫐"),
    ("Ananas", "🍍"),
    ("Vollmilch", "🥛"),
    ("Kirschtomaten", "🍅"),
    # English keys take no part in compounds: these German typos must not
    # end in "ale", "drink", "melon" or "salt".
    ("Emmentale", "🧀"),
    ("Hafedrink", "🌾"),
    ("Wassermelon", "🍉"),
    ("Feldsalt", "🥬"),
])
def test_german_is_unchanged(text, emoji):
    assert emoji_for(text) == emoji
