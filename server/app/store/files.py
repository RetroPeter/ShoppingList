"""Where photo files live and how they are removed (no database access)."""

import logging
from collections.abc import Iterable
from pathlib import Path
import shutil

from .rows import IMAGE_NAME_RE, THUMB_SUFFIX, check_image_name

log = logging.getLogger("shoppinglist")


class FileStore:
    images_dir: Path

    def _list_dir(self, list_id: int) -> Path:
        return self.images_dir / str(int(list_id))

    def remove_list_dirs(self, ids: Iterable[int]) -> None:
        """Delete the photo directories of deleted lists (blocking I/O -
        async callers use asyncio.to_thread). Missing directories are fine."""
        for list_id in ids:
            shutil.rmtree(self._list_dir(list_id), ignore_errors=True)

    def image_path(self, list_id: int, name: str) -> Path:
        """File of a photo; raises ValueError for names we did not generate.
        The caller creates the parent directory before writing."""
        check_image_name(name)
        return self._list_dir(list_id) / name

    def thumb_path(self, list_id: int, name: str) -> Path:
        """Thumbnail file of the photo ``name`` (``<stem>.thumb.jpg``)."""
        check_image_name(name)
        return self._list_dir(list_id) / (name[: -len(".jpg")] + THUMB_SUFFIX)

    def remove_photo_files(self, photos: Iterable[tuple[int, str]]) -> None:
        """Delete image + thumbnail of (list_id, name) pairs whose rows are
        committed away (blocking I/O - async callers use asyncio.to_thread).

        Runs after the commit on purpose: a crash in between leaves an
        orphaned file, never a row pointing at a missing one.
        """
        for list_id, name in photos:
            if not isinstance(name, str) or not IMAGE_NAME_RE.match(name):
                continue
            for path in (self.image_path(list_id, name), self.thumb_path(list_id, name)):
                try:
                    path.unlink(missing_ok=True)
                except OSError:
                    log.warning("could not remove image %s", path.name)
