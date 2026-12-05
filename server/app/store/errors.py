"""Errors the store raises; the API layer maps them to HTTP answers."""


class StoreError(Exception):
    pass


class NotFound(StoreError):
    """The item (in this list) does not exist; the subclasses name other things."""

    kind = "item"
    # What the HTTP API answers.
    detail = "item not found"

    def __init__(self) -> None:
        super().__init__(self.kind)


class ListNotFound(NotFound):
    """The list does not exist (any more)."""

    kind = "list"
    detail = "list_not_found"


class PhotoNotFound(NotFound):
    """The photo does not exist in this list, or is not remembered/usable."""

    kind = "photo"
    detail = "photo not found"


class Conflict(StoreError):
    """A unique constraint was hit: by default the item text already exists in the list."""

    kind = "item"
    detail = "item already exists"

    def __init__(self) -> None:
        super().__init__(self.kind)


class ListExists(Conflict):
    kind = "list"


class BundleExists(Conflict):
    kind = "bundle"


class ThumbExists(Conflict):
    """The photo already has a thumbnail."""

    kind = "thumb"
    detail = "thumbnail exists"


class TransferError(StoreError):
    def __init__(self, detail: str, status: int = 409):
        super().__init__(detail)
        self.status = status


class EmptyText(StoreError):
    """A text item needs text."""


class LabelRequired(StoreError):
    """A remembered photo needs a label (its item needs text)."""


class PhotoLimit(StoreError):
    """The list already has the maximum number of remembered photos."""


class NotAPhoto(StoreError):
    """Remembering only applies to photo items."""
