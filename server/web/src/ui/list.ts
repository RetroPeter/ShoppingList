import type { Controller } from "../controller";
import type { Item } from "../model";
import type { SessionImages } from "../image-cache";
import { el, button, text, confirmation, trashIcon } from "./dom";
import { itemDialog } from "./dialogs";
import { viewer } from "./viewer";
export function listView(
  c: Controller,
  images: SessionImages,
  onDrag: (active: boolean) => void,
): HTMLElement {
  const main = el("main", "list-content");
  const data = c.data;
  if (!data) {
    main.append(el("p", "muted", text(c, "loading")));
    return main;
  }
  const open = data.items.filter((i) => !i.done),
    done = data.items.filter((i) => i.done);
  const openList = el("div", "items");
  openList.setAttribute("role", "list");
  function row(item: Item) {
    const card = el("article", "item" + (item.done ? " completed" : ""));
    card.dataset.id = String(item.id);
    card.setAttribute("role", "listitem");
    const check = el("input", "item-check");
    check.type = "checkbox";
    check.checked = item.done;
    check.setAttribute("aria-label", item.text || text(c, "photo"));
    check.disabled = c.busy;
    check.addEventListener("change", () => void c.toggle(item));
    const label = el(
      "div",
      "item-label",
      el("strong", "item-text", item.text || text(c, "photo")),
      item.author
        ? el("small", "muted", text(c, "author") + " " + item.author)
        : null,
    );
    if (item.photo) {
      const photo = item.photo;
      const img = el("img", "item-photo");
      img.alt = item.text || text(c, "photo");
      void images.get(photo.name, "thumb", c.signal).then(
        (url) => {
          if (img.isConnected) img.src = url;
        },
        () => {
          img.alt = text(c, "photo_missing");
        },
      );
      const view = button(
        "",
        () => viewer(c, images, photo.name),
        "image-button",
      );
      view.setAttribute("aria-label", text(c, "photo") + " " + item.text);
      view.append(img);
      card.append(view);
    } else card.append(el("span", "item-emoji", item.emoji || "•"));
    card.append(check, label);
    const edit = button("✎", () => itemDialog(c, images, item), "icon");
    edit.setAttribute("aria-label", text(c, "edit") + " " + item.text);
    const remove = button("", () => c.remove(item), "icon");
    remove.append(trashIcon());
    remove.setAttribute("aria-label", text(c, "remove") + " " + item.text);
    const actions = el("div", "item-actions", edit, remove);
    if (!item.done) {
      const handle = button("≡", () => {}, "icon drag-handle");
      handle.setAttribute("aria-label", text(c, "reorder") + " " + item.text);
      handle.disabled = c.busy;
      let dragging = false;
      handle.addEventListener("pointerdown", (e) => {
        if (c.busy) return;
        dragging = true;
        openList.setPointerCapture(e.pointerId);
        card.classList.add("dragging");
        onDrag(true);
        e.preventDefault();
      });
      openList.addEventListener("pointermove", (e) => {
        if (!dragging) return;
        const target = document
          .elementFromPoint(e.clientX, e.clientY)
          ?.closest<HTMLElement>(".items > .item");
        if (target && target !== card && target.parentNode === openList) {
          const bounds = target.getBoundingClientRect();
          openList.insertBefore(
            card,
            e.clientY > bounds.top + bounds.height / 2
              ? target.nextSibling
              : target,
          );
        }
      });
      const drop = () => {
        if (!dragging) return;
        dragging = false;
        card.classList.remove("dragging");
        const ids = [...openList.children].map((n) =>
          Number((n as HTMLElement).dataset.id),
        );
        const position = ids.indexOf(item.id);
        onDrag(false);
        void c.move(item.id, position > 0 ? ids[position - 1] : null);
      };
      openList.addEventListener("pointerup", drop);
      openList.addEventListener("pointercancel", () => {
        if (!dragging) return;
        dragging = false;
        onDrag(false);
        c.emit();
      });
      actions.append(handle);
    }
    card.append(actions);
    return card;
  }
  for (const item of open) openList.append(row(item));
  if (!open.length)
    main.append(
      el(
        "section",
        "empty",
        el("span", "empty-icon", "✓"),
        el("h2", "", text(c, "empty")),
        el("p", "muted", text(c, "emptyBody")),
      ),
    );
  main.append(openList);
  if (done.length) {
    const section = el(
      "section",
      "done-section",
      el(
        "div",
        "section-heading",
        el("h2", "", text(c, "done") + " (" + done.length + ")"),
        button(
          text(c, "clearDone"),
          () =>
            confirmation(c, text(c, "clearDone"), text(c, "clearConfirm"), () =>
              c.clearDone(),
            ),
          "button subtle",
        ),
      ),
    );
    const items = el("div", "items");
    for (const item of done) items.append(row(item));
    section.append(items);
    main.append(section);
  }
  main.append(el("p", "muted gesture-hint", text(c, "hint")));
  return main;
}
