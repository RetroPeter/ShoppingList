"""Emoji mapping for common grocery items, German and English.

An emoji the user typed wins (split_emoji, first one anywhere in the
text). Otherwise lookup, first hit wins:
1. exact word (also without umlauts: "kase" -> käse) (lowercase), then simple plural/stem variants
2. per word of a multi-word item ("rote Zwiebeln", "Bio-Milch"), last first
3. compound words ending in a known word ("Kirschtomaten", "Vollmilch")
4. typos: edit distance 1 (2 for long words), only if every equally close
   word maps to the same emoji - "Tomateb" -> 🍅, but no guessing between
   two different emojis
5. _FALLBACK: category words that have no emoji of their own
   (Whisky -> tumbler glass); they go through the same steps 1-4
Anything else stays without an emoji.
"""

import hashlib
import json
import re

_EMOJI: dict[str, str] = {
    # Obst
    "apfel": "🍎", "äpfel": "🍎", "birne": "🍐", "birnen": "🍐",
    "banane": "🍌", "bananen": "🍌", "orange": "🍊", "orangen": "🍊",
    "zitrone": "🍋", "zitronen": "🍋", "erdbeere": "🍓", "erdbeeren": "🍓",
    "beere": "🫐", "beeren": "🫐", "blaubeere": "🫐", "blaubeeren": "🫐",
    "traube": "🍇", "trauben": "🍇", "weintraube": "🍇", "weintrauben": "🍇",
    "melone": "🍈", "wassermelone": "🍉", "pfirsich": "🍑", "pfirsiche": "🍑",
    "kirsche": "🍒", "kirschen": "🍒", "mango": "🥭", "ananas": "🍍",
    "kiwi": "🥝", "kiwis": "🥝", "avocado": "🥑", "avocados": "🥑",
    # vegetables
    "tomate": "🍅", "tomaten": "🍅", "möhre": "🥕", "möhren": "🥕",
    "karotte": "🥕", "karotten": "🥕", "kartoffel": "🥔", "kartoffeln": "🥔",
    "zwiebel": "🧅", "zwiebeln": "🧅", "knoblauch": "🧄", "paprika": "🫑",
    "gurke": "🥒", "gurken": "🥒", "brokkoli": "🥦", "blumenkohl": "🥦",
    "spinat": "🥬", "salat": "🥬", "kohl": "🥬", "feldsalat": "🥬",
    "radieschen": "🌱", "pilz": "🍄", "pilze": "🍄", "mais": "🌽",
    "erbse": "🫛", "erbsen": "🫛", "linse": "🫘", "linsen": "🫘",
    "kichererbse": "🫘", "kichererbsen": "🫘", "bohne": "🫘", "bohnen": "🫘",
    "kidneybohne": "🫘", "kidneybohnen": "🫘", "chili": "🌶", "chilis": "🌶",
    "fenchel": "🌿", "sellerie": "🌿", "spargel": "🌿", "kürbis": "🎃",
    "tomatenmark": "🥫",
    # Brot & Backwaren
    "brot": "🍞", "vollkornbrot": "🍞", "roggenbrot": "🍞",
    "pumpernickel": "🍞", "toastbrot": "🍞", "toast": "🍞",
    "brötchen": "🥖", "baguette": "🥖", "croissant": "🥐", "croissants": "🥐",
    "brezel": "🥨", "brezeln": "🥨", "butterbrezel": "🥨",
    "kekse": "🍪", "plätzchen": "🍪", "kuchen": "🍰", "torte": "🍰",
    # Milchprodukte & Eier
    "käse": "🧀", "frischkäse": "🧀", "mozzarella": "🧀", "parmesan": "🧀",
    "gouda": "🧀", "emmentaler": "🧀", "butter": "🧈", "milch": "🥛",
    "haferdrink": "🌾", "sojadrink": "🫘", "mandeldrink": "🌰",
    "joghurt": "🥛", "quark": "🥛", "buttermilch": "🥛", "sahne": "🥛",
    "schmand": "🥛", "creme fraiche": "🥛", "ei": "🥚", "eier": "🥚",
    # Fleisch & Fisch
    "hackfleisch": "🥩", "rinderhack": "🥩", "steak": "🥩",
    "rindersteak": "🥩", "fleisch": "🥩", "frikadellen": "🥩",
    "hähnchen": "🍗", "hähnchenbrust": "🍗", "hähnchenfilet": "🍗",
    "schinken": "🥓", "speck": "🥓", "wurst": "🌭", "würstchen": "🌭",
    "bratwurst": "🌭", "salami": "🍖", "lachs": "🐟", "forelle": "🐟",
    "fisch": "🐟", "thunfisch": "🐟", "hering": "🐟", "seelachs": "🐟",
    "garnele": "🦐", "garnelen": "🦐",
    # Getreide, Nudeln & Co
    "reis": "🍚", "nudeln": "🍝", "pasta": "🍝", "spaghetti": "🍝",
    "penne": "🍝", "lasagne": "🍝", "müsli": "🥣", "cornflakes": "🥣",
    "haferflocken": "🌾", "flocken": "🌾", "mehl": "🌾", "grieß": "🌾",
    # spices & spreads
    "salz": "🧂", "pfeffer": "🌶", "öl": "🫗", "olivenöl": "🫒",
    "essig": "🫗", "balsamico": "🫗", "sojasauce": "🫗", "honig": "🍯",
    "marmelade": "🍓", "nutella": "🍫", "curry": "🍛", "currypulver": "🍛",
    "oregano": "🌿", "basilikum": "🌿", "rosmarin": "🌿", "dill": "🌿",
    "thymian": "🌿", "paprikapulver": "🫑", "ketchup": "🍅", "mayonnaise": "🥚",
    "senf": "🥫",
    # drinks
    "wasser": "💧", "mineralwasser": "💧", "limonade": "🥤", "cola": "🥤",
    "cola light": "🥤", "schorle": "🥤", "saft": "🧃", "apfelsaft": "🧃",
    "kaffee": "☕", "kaffeebohnen": "☕", "instantkaffee": "☕",
    "tee": "🍵", "teebeutel": "🍵", "eistee": "🧋", "kakao": "☕",
    "bier": "🍺", "radler": "🍺", "wein": "🍷", "sekt": "🍾",
    # sweets & snacks
    "süßigkeiten": "🍬", "bonbons": "🍬", "lollipop": "🍭",
    "lollipops": "🍭", "gummibärchen": "🐻", "schokolade": "🍫",
    "schoggi": "🍫", "pralinen": "🍬", "riegel": "🍫",
    "nuss": "🥜", "nüsse": "🥜", "mandel": "🥜", "mandeln": "🥜",
    "erdnuss": "🥜", "erdnüsse": "🥜", "nussmix": "🥜",
    # Sonstiges Essen
    "suppe": "🍲", "pizza": "🍕", "frostpizza": "🍕", "eis": "🍨",
    # Haushalt
    "müllsack": "🗑", "müllsäcke": "🗑", "müllbeutel": "🗑",
    "toilettenpapier": "🧻", "küchentücher": "🧻", "papierhandtücher": "🧻",
    "waschmittel": "🧼", "spülmittel": "🧴", "reiniger": "🧴",
    "batterie": "🔋", "batterien": "🔋", "kerze": "🕯", "kerzen": "🕯",
    "duschgel": "🧴", "shampoo": "🧴", "zahnpasta": "🦷", "seife": "🧼",
    # more fruit & vegetables
    "limette": "🍋", "limetten": "🍋", "grapefruit": "🍊", "mandarine": "🍊",
    "mandarinen": "🍊", "clementine": "🍊", "clementinen": "🍊",
    "nektarine": "🍑", "nektarinen": "🍑", "aprikose": "🍑", "aprikosen": "🍑",
    "himbeere": "🍓", "himbeeren": "🍓", "johannisbeeren": "🍇",
    "kokosnuss": "🥥", "kokos": "🥥", "kokosmilch": "🥥",
    "aubergine": "🍆", "auberginen": "🍆", "zucchini": "🥒",
    "ingwer": "🫚", "süßkartoffel": "🍠", "süßkartoffeln": "🍠",
    "olive": "🫒", "oliven": "🫒", "rucola": "🥬", "kohlrabi": "🥬",
    "lauch": "🧅", "frühlingszwiebeln": "🧅", "petersilie": "🌿",
    "schnittlauch": "🌿", "koriander": "🌿", "minze": "🌿",
    # more dairy, meat, fish
    "skyr": "🥛", "kefir": "🥛", "feta": "🧀", "halloumi": "🧀",
    "camembert": "🧀", "brie": "🧀", "cheddar": "🧀", "ricotta": "🧀",
    "mascarpone": "🧀", "hähnchenschenkel": "🍗", "pute": "🍗",
    "putenbrust": "🍗", "chicken nuggets": "🍗", "tofu": "🧈",
    "krabben": "🦐", "tintenfisch": "🦑", "muscheln": "🦪",
    # baking & pantry
    "zucker": "🍬", "puderzucker": "🍬", "hefe": "🍞", "backpulver": "🧁",
    "vanillezucker": "🧁", "muffins": "🧁", "donuts": "🍩", "waffeln": "🧇",
    "pfannkuchen": "🥞", "dose": "🥫", "konserve": "🥫", "ravioli": "🥫",
    "rapsöl": "🫗", "sonnenblumenöl": "🫗", "sojasoße": "🫗",
    "tomatensoße": "🍅", "tomatensauce": "🍅", "passierte tomaten": "🍅",
    "pommes": "🍟", "chips": "🍟", "popcorn": "🍿", "cracker": "🍘",
    "reiswaffeln": "🍘", "sushi": "🍣", "burger": "🍔", "tortillas": "🌮",
    "wraps": "🌯", "brühe": "🍲", "gemüsebrühe": "🍲",
    # more drinks
    "sprudel": "💧", "fanta": "🥤", "sprite": "🥤", "spezi": "🥤",
    "mate": "🧉", "energy drink": "🥤", "orangensaft": "🧃", "smoothie": "🥤",
    "rotwein": "🍷", "weißwein": "🍷", "rosé": "🍷", "prosecco": "🍾",
    "champagner": "🍾", "pils": "🍺", "weizen": "🍺", "weißbier": "🍺",
    "kölsch": "🍺", "hafermilch": "🌾",
    # household, hygiene, other
    "zahnbürste": "🪥", "zahnbürsten": "🪥", "rasierer": "🪒",
    "taschentücher": "🧻", "klopapier": "🧻", "schwamm": "🧽",
    "schwämme": "🧽", "spülmaschinentabs": "🧼", "handseife": "🧼",
    "windeln": "👶", "pflaster": "🩹", "tabletten": "💊", "medikamente": "💊",
    "katzenfutter": "🐈", "hundefutter": "🐕", "blumen": "💐",
    "glühbirne": "💡", "glühbirnen": "💡", "streichhölzer": "🔥",
}

# English words: lists are often mixed, and an English word must not fall
# through to a German stem or typo ("beer" -> Beere, "bananas" -> Ananas).
# Exact words win before stems, compounds and typos, so they come first.
_ENGLISH: dict[str, str] = {
    # fruit
    "apple": "🍎", "apples": "🍎", "pear": "🍐", "pears": "🍐",
    "banana": "🍌", "bananas": "🍌", "oranges": "🍊", "lemon": "🍋",
    "lemons": "🍋", "lime": "🍋", "limes": "🍋", "strawberry": "🍓",
    "strawberries": "🍓", "raspberry": "🍓", "raspberries": "🍓",
    "blueberry": "🫐", "blueberries": "🫐", "berries": "🫐", "grapes": "🍇",
    "melon": "🍈", "watermelon": "🍉", "peach": "🍑", "peaches": "🍑",
    "apricot": "🍑", "apricots": "🍑", "nectarine": "🍑", "nectarines": "🍑",
    "cherry": "🍒", "cherries": "🍒", "mangos": "🥭", "mangoes": "🥭",
    "pineapple": "🍍", "coconut": "🥥", "tangerine": "🍊", "tangerines": "🍊",
    # vegetables
    "tomato": "🍅", "tomatoes": "🍅", "carrot": "🥕", "carrots": "🥕",
    "potato": "🥔", "potatoes": "🥔", "sweet potato": "🍠",
    "sweet potatoes": "🍠", "onion": "🧅", "onions": "🧅", "leek": "🧅",
    "spring onions": "🧅", "garlic": "🧄", "bell pepper": "🫑",
    "peppers": "🫑", "cucumber": "🥒", "cucumbers": "🥒", "broccoli": "🥦",
    "cauliflower": "🥦", "spinach": "🥬", "lettuce": "🥬", "cabbage": "🥬",
    "kale": "🥬", "mushroom": "🍄", "mushrooms": "🍄", "corn": "🌽",
    "sweetcorn": "🌽", "peas": "🫛", "lentils": "🫘", "chickpeas": "🫘",
    "beans": "🫘", "kidney beans": "🫘", "chillies": "🌶", "chilies": "🌶",
    "pumpkin": "🎃", "eggplant": "🍆", "courgette": "🥒", "ginger": "🫚",
    "olives": "🫒", "parsley": "🌿", "basil": "🌿", "coriander": "🌿",
    "cilantro": "🌿", "mint": "🌿", "chives": "🌿", "herbs": "🌿",
    "celery": "🌿", "asparagus": "🌿", "radishes": "🌱", "tomato paste": "🥫",
    # bread & bakery
    "bread": "🍞", "loaf": "🍞", "rolls": "🥖", "bread rolls": "🥖",
    "bagels": "🥯", "bagel": "🥯", "pretzel": "🥨", "pretzels": "🥨",
    "cookies": "🍪", "biscuits": "🍪", "cake": "🍰",
    # dairy & eggs
    "cheese": "🧀", "cream cheese": "🧀", "milk": "🥛", "oat milk": "🌾",
    "soy milk": "🫘", "almond milk": "🌰", "yogurt": "🥛", "yoghurt": "🥛",
    "cream": "🥛", "sour cream": "🥛", "egg": "🥚", "eggs": "🥚",
    # meat & fish
    "minced meat": "🥩", "ground beef": "🥩", "beef": "🥩", "meat": "🥩",
    "meatballs": "🥩", "chicken": "🍗", "chicken breast": "🍗",
    "turkey": "🍗", "ham": "🥓", "bacon": "🥓", "sausage": "🌭",
    "sausages": "🌭", "salmon": "🐟", "trout": "🐟", "fish": "🐟",
    "tuna": "🐟", "shrimp": "🦐", "prawns": "🦐", "squid": "🦑",
    "mussels": "🦪",
    # pantry
    "rice": "🍚", "noodles": "🍝", "oats": "🌾", "oatmeal": "🌾",
    "porridge": "🥣", "cereal": "🥣", "granola": "🥣", "flour": "🌾",
    "salt": "🧂", "pepper": "🌶", "oil": "🫗", "olive oil": "🫒",
    "vinegar": "🫗", "soy sauce": "🫗", "honey": "🍯", "jam": "🍓",
    "peanut butter": "🥜", "mustard": "🥫", "sugar": "🍬", "yeast": "🍞",
    "baking powder": "🧁", "tinned tomatoes": "🥫", "canned tomatoes": "🥫",
    "soup": "🍲", "stock": "🍲", "broth": "🍲", "fries": "🍟",
    "crisps": "🍟", "crackers": "🍘", "pancakes": "🥞", "waffles": "🧇",
    # drinks
    "water": "💧", "sparkling water": "💧", "lemonade": "🥤", "soda": "🥤",
    "juice": "🧃", "orange juice": "🧃", "apple juice": "🧃",
    "coffee": "☕", "coffee beans": "☕", "tea": "🍵", "tea bags": "🍵",
    "iced tea": "🧋", "cocoa": "☕", "hot chocolate": "☕", "beer": "🍺",
    "beers": "🍺", "lager": "🍺", "ale": "🍺", "cider": "🍺", "wine": "🍷",
    "red wine": "🍷", "white wine": "🍷", "sparkling wine": "🍾",
    "champagne": "🍾",
    # sweets & snacks
    "sweets": "🍬", "candy": "🍬", "gummy bears": "🐻", "chocolate": "🍫",
    "chocolate bar": "🍫", "nuts": "🥜", "peanuts": "🥜", "almonds": "🥜",
    "ice cream": "🍨",
    # household & hygiene
    "bin bags": "🗑", "trash bags": "🗑", "garbage bags": "🗑",
    "toilet paper": "🧻", "toilet roll": "🧻", "kitchen roll": "🧻",
    "paper towels": "🧻", "tissues": "🧻", "laundry detergent": "🧼",
    "detergent": "🧼", "washing up liquid": "🧴", "dish soap": "🧴",
    "dishwasher tabs": "🧼", "soap": "🧼", "hand soap": "🧼",
    "shower gel": "🧴", "toothpaste": "🦷", "toothbrush": "🪥",
    "toothbrushes": "🪥", "razor": "🪒", "sponge": "🧽", "sponges": "🧽",
    "batteries": "🔋", "battery": "🔋", "candle": "🕯", "candles": "🕯",
    "diapers": "👶", "nappies": "👶", "plasters": "🩹", "band-aids": "🩹",
    "medicine": "💊", "painkillers": "💊", "cat food": "🐈",
    "dog food": "🐕", "flowers": "💐", "light bulb": "💡",
    "light bulbs": "💡", "matches": "🔥",
}

# Steps 1, 2 and 4 use German and English together; compounds (step 3)
# are German only - English keys like "ale" or "drink" would catch German
# words ending in them ("Emmentale", "Haferdrink" typos).
_WORDS: dict[str, str] = {**_EMOJI, **_ENGLISH}

# Category fallbacks: words without an emoji of their own get the closest
# generic one (a spirit -> tumbler glass, a sauce -> pouring liquid).
_FALLBACK: dict[str, str] = {
    # spirits -> tumbler glass
    "whisky": "🥃", "whiskey": "🥃", "rum": "🥃", "gin": "🥃", "wodka": "🥃",
    "vodka": "🥃", "schnaps": "🥃", "likör": "🥃", "korn": "🥃",
    "obstler": "🥃", "cognac": "🥃", "brandy": "🥃", "tequila": "🥃",
    "amaretto": "🥃", "jägermeister": "🥃", "ouzo": "🥃", "grappa": "🥃",
    "aperol": "🍹", "cocktail": "🍹", "martini": "🍸", "campari": "🍹",
    # other bottled / liquid things -> bottle / pouring liquid
    "sirup": "🫗", "soße": "🫗", "sauce": "🫗", "dressing": "🫗",
    "sprühsahne": "🥛", "milchshake": "🥤", "getränk": "🥤", "getränke": "🥤",
    "flasche": "🍾", "flaschen": "🍾", "kasten": "🍺",
    # generic food groups
    "obst": "🍎", "gemüse": "🥦", "kräuter": "🌿", "gewürz": "🧂",
    "gewürze": "🧂", "aufschnitt": "🥓", "aufstrich": "🍯",
    "brotaufstrich": "🍯", "snacks": "🍿", "knabberzeug": "🍿",
    "tiefkühl": "🧊", "eiswürfel": "🧊", "futter": "🐾",
    # generic household
    "putzmittel": "🧴", "tabs": "🧼", "folie": "🧻", "alufolie": "🧻",
    "frischhaltefolie": "🧻", "backpapier": "🧻", "tüten": "🛍", "beutel": "🛍",
}

_FALLBACK_ENGLISH: dict[str, str] = {
    "spirits": "🥃", "liquor": "🥃", "syrup": "🫗", "drink": "🥤",
    "drinks": "🥤", "fruit": "🍎", "vegetables": "🥦", "veggies": "🥦",
    "spices": "🧂", "cold cuts": "🥓", "spread": "🍯", "snack": "🍿",
    "frozen": "🧊", "ice cubes": "🧊", "pet food": "🐾", "cleaner": "🧴",
    "cleaning supplies": "🧴", "foil": "🧻", "cling film": "🧻",
    "baking paper": "🧻", "bags": "🛍",
}

_FALLBACKS: dict[str, str] = {**_FALLBACK, **_FALLBACK_ENGLISH}


def _normalize(text: str) -> str:
    t = text.lower().strip()
    t = re.sub(r"^[^0-9a-zäöüß]+", "", t)
    return re.sub(r"\s+", " ", t).strip()


def _fold(word: str) -> str:
    """Umlaut-free spelling, for keyboards/typists that skip them."""
    return word.replace("ä", "a").replace("ö", "o").replace("ü", "u").replace("ß", "ss")


_FOLDED: dict[int, dict[str, str]] = {}


def _folded(table: dict[str, str]) -> dict[str, str]:
    key = id(table)
    if key not in _FOLDED:
        _FOLDED[key] = {_fold(k): v for k, v in table.items()}
    return _FOLDED[key]


def _stem_lookup(word: str, table: dict[str, str]) -> str | None:
    for tab, w in ((table, word), (_folded(table), _fold(word))):
        if w in tab:
            return tab[w]
        for candidate in (w + "n", w + "en", w + "s", w.rstrip("n"), w.rstrip("s")):
            if candidate in tab:
                return tab[candidate]
    return None


def _compound_lookup(word: str, table: dict[str, str]) -> str | None:
    """Longest known word the item ends with: "kirschtomaten" -> "tomaten".

    Keys shorter than 3 letters are skipped - "ei"/"öl" would match far too
    much ("brei", "kohl" ...).
    """
    best = None
    for key in table:
        if len(key) >= 3 and len(word) > len(key) and word.endswith(key):
            if best is None or len(key) > len(best):
                best = key
    return table[best] if best else None


def _exact(t: str, table: dict[str, str], compounds: dict[str, str]) -> str | None:
    words = [w for w in re.split(r"[\s-]+", t) if w]
    for candidate in [t, *reversed(words)]:
        hit = _stem_lookup(candidate, table)
        if hit:
            return hit
    for candidate in [t.replace(" ", "").replace("-", ""), *reversed(words)]:
        hit = _compound_lookup(candidate, compounds)
        if hit:
            return hit
    return None


def _distance(a: str, b: str, limit: int) -> int:
    """Optimal string alignment distance (a swap of two letters counts 1).

    Returns limit + 1 as soon as the distance must exceed limit.
    """
    if abs(len(a) - len(b)) > limit:
        return limit + 1
    prev2: list[int] = []
    prev = list(range(len(b) + 1))
    for i in range(1, len(a) + 1):
        cur = [i] + [0] * len(b)
        for j in range(1, len(b) + 1):
            cost = 0 if a[i - 1] == b[j - 1] else 1
            cur[j] = min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            if i > 1 and j > 1 and a[i - 1] == b[j - 2] and a[i - 2] == b[j - 1]:
                cur[j] = min(cur[j], prev2[j - 2] + 1)
        if min(cur) > limit:
            return limit + 1
        prev2, prev = prev, cur
    return prev[-1]


def _fuzzy(t: str) -> str | None:
    """Typo tolerance: nearest known word, but only when unambiguous."""
    words = [w for w in re.split(r"[\s-]+", t) if w]
    for candidate in dict.fromkeys([t, *reversed(words)]):
        # Short words are too easy to confuse ("brei"/"brie", "maus"/"mais").
        if len(candidate) < 5:
            continue
        limit = 1 if len(candidate) < 8 else 2
        best = limit + 1
        emojis: set[str] = set()
        for table in (_WORDS, _FALLBACKS):
            for key, emoji in table.items():
                if len(key) < 5:
                    continue
                d = _distance(candidate, key, limit)
                if d < best:
                    best, emojis = d, {emoji}
                elif d == best:
                    emojis.add(emoji)
        if best <= limit and len(emojis) == 1:
            return emojis.pop()
    return None


# Code point ranges that start an emoji (Extended_Pictographic, roughly):
# symbols & pictographs, dingbats, misc symbols/technical, arrows block.
_EMOJI_START = (
    (0x1F000, 0x1FAFF),
    (0x2600, 0x27BF),
    (0x2300, 0x23FF),
    (0x2B00, 0x2BFF),
)
_REGIONAL = (0x1F1E6, 0x1F1FF)  # two of them form a flag
_SKIN_TONE = (0x1F3FB, 0x1F3FF)
_VS16, _ZWJ = 0xFE0F, 0x200D


def _in(cp: int, rng: tuple[int, int]) -> bool:
    return rng[0] <= cp <= rng[1]


def _is_start(cp: int) -> bool:
    return any(_in(cp, r) for r in _EMOJI_START)


def split_emoji(text: str) -> tuple[str | None, str]:
    """First emoji anywhere in the text, and the text without it.

    Keeps sequences together: skin tones, variation selector, ZWJ families
    (👨‍👩‍👧) and flags (🇩🇪). Further emojis stay in the text.
    """
    cps = [ord(c) for c in text]
    i = 0
    while i < len(cps):
        cp = cps[i]
        if _in(cp, _REGIONAL):
            end = i + 2 if i + 1 < len(cps) and _in(cps[i + 1], _REGIONAL) else i + 1
        elif _is_start(cp):
            end = i + 1
            while end < len(cps):
                nxt = cps[end]
                if nxt == _VS16 or _in(nxt, _SKIN_TONE):
                    end += 1
                elif nxt == _ZWJ and end + 1 < len(cps) and _is_start(cps[end + 1]):
                    end += 2
                else:
                    break
        else:
            i += 1
            continue
        emoji = text[i:end]
        rest = re.sub(r"\s+", " ", text[:i] + " " + text[end:]).strip()
        return emoji, rest
    return None, text


def _display(key: str, german: bool) -> str:
    # German nouns are capitalized ("Passierte Tomaten"), English items
    # only at the start ("Tomato paste").
    return key.title() if german else key[:1].upper() + key[1:]


def _word_list() -> list[dict[str, str]]:
    words: dict[str, dict[str, str]] = {}
    tables = ((_EMOJI, True), (_FALLBACK, True), (_ENGLISH, False), (_FALLBACK_ENGLISH, False))
    for table, german in tables:
        for key, emoji in table.items():
            word = _display(key, german)
            words.setdefault(word.casefold(), {"word": word, "emoji": emoji})
    return sorted(words.values(), key=lambda w: w["word"].casefold())


# Known words for client-side autocompletion (GET /words). Clients only
# suggest them; the emoji of an item is still assigned here on save.
WORDS: list[dict[str, str]] = _word_list()
WORDS_HASH: str = hashlib.sha256(
    json.dumps(WORDS, ensure_ascii=False, sort_keys=True).encode()
).hexdigest()[:16]


def emoji_for(text: str) -> str | None:
    """Return the emoji for an item, or None when the item is not recognized."""
    t = _normalize(text)
    if not t:
        return None
    return _exact(t, _WORDS, _EMOJI) or _exact(t, _FALLBACKS, _FALLBACK) or _fuzzy(t)


def resolve(text: str) -> tuple[str, str | None]:
    """(text to store, emoji) for user input.

    A typed emoji wins and is taken out of the text so it does not show
    twice. An item that is only an emoji keeps it as its text.
    """
    typed, rest = split_emoji(text)
    if typed:
        return (rest or typed), typed
    return text, emoji_for(text)
