import { ApiClient, ApiError } from "./api";
import { StorageStore, remember, forget } from "./storage";
import type {
  Preferences,
  ListData,
  Info,
  Word,
  Item,
  LibraryPhoto,
  Language,
  BundleList,
  Membership,
} from "./model";
import { displayText } from "./model";
import {
  normalizeCode,
  makeShareLink,
  makeBundleLink,
  safeHttp,
} from "./links";
type Listener = () => void;
export class Controller {
  prefs: Preferences;
  data: ListData | null = null;
  info: Info | null = null;
  private shareLinks = new Map<string, string>();
  words: Word[] = [];
  error: unknown = null;
  message = "";
  messageTarget = "";
  busy = false;
  storageFailed = false;
  undo: (() => Promise<void>) | null = null;
  private listeners = new Set<Listener>();
  private generation = 0;
  private abort = new AbortController();
  private pollAbort = new AbortController();
  private read = 0;
  private visible = true;
  private loop = 0;
  private pollingError: unknown = null;
  constructor(
    readonly base: URL,
    readonly store: StorageStore,
    private factory = (b: URL, c: string | null) => new ApiClient(b, c),
  ) {
    this.prefs = store.load();
    this.storageFailed = store.failed;
  }
  get client() {
    return this.factory(this.base, this.prefs.activeCode);
  }
  get session() {
    return this.generation;
  }
  get signal() {
    return this.abort.signal;
  }
  get needsPrivacy() {
    return (
      !!this.info?.privacy && this.info.privacy.hash !== this.prefs.privacyHash
    );
  }
  subscribe(fn: Listener) {
    this.listeners.add(fn);
    return () => this.listeners.delete(fn);
  }
  emit() {
    this.listeners.forEach((fn) => fn());
  }
  save() {
    if (!this.store.save(this.prefs).persisted) this.storageFailed = true;
    this.emit();
  }
  async initialize() {
    await this.loadMetadata();
    if (this.prefs.activeCode) await this.activate(this.prefs.activeCode);
  }
  private async loadMetadata() {
    const generation = this.generation;
    const signal = this.signal;
    try {
      const api = this.factory(this.base, null);
      const info = await api.info(signal);
      if (generation !== this.generation || signal.aborted) return;
      this.info = info;
      if (info.words_hash) {
        const cached = this.loadWords();
        if (cached?.hash === info.words_hash) this.words = cached.words;
        else {
          const result = await api.words(signal);
          if (generation !== this.generation || signal.aborted) return;
          this.words = result.words;
          try {
            localStorage.setItem(
              this.store.key + ":words",
              JSON.stringify(result),
            );
          } catch {
            /* Optional public word cache. */
          }
        }
      }
    } catch (e) {
      if (generation === this.generation && !signal.aborted) this.error = e;
    }
    this.emit();
  }
  private loadWords(): { hash: string; words: Word[] } | null {
    try {
      const x = JSON.parse(
        localStorage.getItem(this.store.key + ":words") || "null",
      );
      return Array.isArray(x?.words) ? x : null;
    } catch {
      return null;
    }
  }
  settings(author: string, language: Language) {
    this.prefs = {
      ...this.prefs,
      author: author.trim().slice(0, 40),
      language,
    };
    this.save();
  }
  acknowledgePrivacy() {
    this.prefs = {
      ...this.prefs,
      privacyHash: this.info?.privacy?.hash ?? null,
    };
    this.save();
  }
  private reset() {
    this.shareLinks.clear();
    this.pollAbort.abort();
    this.pollAbort = new AbortController();
    this.abort.abort();
    this.abort = new AbortController();
    this.generation++;
    this.loop++;
    this.read++;
    this.data = null;
    this.message = "";
    this.messageTarget = "";
    this.undo = null;
    this.busy = false;
    this.error = null;
    this.pollingError = null;
  }
  shareCandidates(): Membership[] {
    const active = this.prefs.memberships.filter(
      (m) => m.code === this.prefs.activeCode,
    );
    return [
      ...active,
      ...this.prefs.memberships.filter((m) => m.code !== this.prefs.activeCode),
    ];
  }
  private shareBase(): URL {
    return safeHttp(this.info?.share_url ?? null) ?? this.base;
  }
  async shareLink(codes: string[]): Promise<string> {
    if (codes.length === 1) return makeShareLink(this.shareBase(), codes[0]);
    const key = codes.join(",");
    const cached = this.shareLinks.get(key);
    if (cached) return cached;
    const r = await this.factory(this.base, null).createBundle(
      codes,
      this.signal,
    );
    const token = typeof r?.token === "string" ? normalizeCode(r.token) : null;
    if (!token) throw new ApiError(200, "invalid_response");
    const link = makeBundleLink(this.shareBase(), token);
    this.shareLinks.set(key, link);
    return link;
  }
  clearShareCache() {
    this.shareLinks.clear();
  }
  async bundleLists(token: string): Promise<BundleList[]> {
    const r = await this.factory(this.base, null).bundle(token, this.signal);
    const known = new Set(this.prefs.memberships.map((m) => m.code));
    return r.lists
      .map((x) => ({ code: normalizeCode(x.code) ?? "", name: x.name }))
      .filter((x) => x.code && !known.has(x.code));
  }
  async joinBundle(lists: BundleList[]): Promise<boolean> {
    if (!lists.length) return false;
    let prefs = this.prefs;
    for (const x of lists) prefs = remember(prefs, x);
    this.prefs = { ...prefs, activeCode: lists[0].code };
    this.save();
    await this.activate(lists[0].code);
    return true;
  }
  async activate(code: string) {
    if (!this.prefs.memberships.some((x) => x.code === code)) return;
    this.reset();
    this.prefs = { ...this.prefs, activeCode: code };
    this.save();
    const generation = this.generation;
    await this.refresh();
    if (generation === this.generation && this.visible && this.data)
      this.poll(generation, ++this.loop);
  }
  async create(name: string) {
    if (this.busy) return false;
    const generation = this.generation;
    this.busy = true;
    this.emit();
    try {
      const r = await this.factory(this.base, null).create(name, this.signal);
      if (generation !== this.generation) return false;
      this.prefs = remember(this.prefs, r);
      this.save();
      await this.activate(normalizeCode(r.code)!);
      return true;
    } catch (e) {
      if (generation === this.generation) this.error = e;
      return false;
    } finally {
      if (generation === this.generation) {
        this.busy = false;
        this.emit();
      }
    }
  }
  async join(raw: string) {
    const code = normalizeCode(raw);
    if (!code) {
      this.error = new ApiError(0, "invalid_code");
      this.emit();
      return false;
    }
    if (this.busy) return false;
    const generation = this.generation;
    this.busy = true;
    this.emit();
    try {
      const result = await this.factory(this.base, code).list(this.signal);
      if (generation !== this.generation) return false;
      this.prefs = remember(this.prefs, { code, name: result.name });
      this.save();
      await this.activate(code);
      return true;
    } catch (e) {
      if (generation === this.generation) this.error = e;
      return false;
    } finally {
      if (generation === this.generation) {
        this.busy = false;
        this.emit();
      }
    }
  }
  async leave() {
    const code = this.prefs.activeCode;
    if (!code) return;
    this.reset();
    this.prefs = forget(this.prefs, code);
    this.save();
    if (this.prefs.activeCode) await this.activate(this.prefs.activeCode);
  }
  /** Deletes the list on the server, then leaves it here. */
  async deleteList(): Promise<boolean> {
    if (this.busy) return false;
    const generation = this.generation;
    const api = this.client;
    const signal = this.signal;
    this.busy = true;
    this.error = null;
    this.emit();
    try {
      try {
        await api.deleteList(signal);
      } catch (e) {
        // Already gone on the server: nothing left to delete.
        if ((e as ApiError)?.detail !== "list_not_found") throw e;
      }
      if (generation !== this.generation) return false;
      await this.leave();
      this.busy = false;
      this.emit();
      return true;
    } catch (e) {
      if (generation === this.generation && !signal.aborted) this.error = e;
      return false;
    } finally {
      if (generation === this.generation) {
        this.busy = false;
        this.emit();
      }
    }
  }
  async refresh(throwOnError = false) {
    const code = this.prefs.activeCode;
    if (!code) return;
    const generation = this.generation;
    const read = ++this.read;
    try {
      const data = await this.client.list(this.signal);
      if (generation !== this.generation || read !== this.read) return;
      this.data = data;
      this.error = null;
      this.prefs = {
        ...this.prefs,
        memberships: this.prefs.memberships.map((m) =>
          m.code === code ? { ...m, name: data.name } : m,
        ),
      };
      this.save();
    } catch (e) {
      if (generation !== this.generation || this.signal.aborted) return;
      if (throwOnError) throw e;
      await this.handle(e, generation);
    }
  }
  private async handle(e: unknown, generation: number) {
    if (generation !== this.generation) return;
    this.error = e;
    if ((e as ApiError)?.detail === "list_not_found") {
      await this.leave();
      this.message = "list_gone";
    }
    this.emit();
  }
  private async poll(generation: number, loop: number) {
    let failures = 0;
    while (
      this.visible &&
      generation === this.generation &&
      loop === this.loop &&
      this.data
    ) {
      try {
        const r = await this.client.events(
          this.data.revision,
          this.pollAbort.signal,
        );
        if (generation !== this.generation || loop !== this.loop) return;
        if (r.revision > this.data.revision) {
          await this.refresh(true);
        }
        if (failures > 0 && this.info) await this.loadMetadata();
        failures = 0;
        if (this.pollingError && this.error === this.pollingError) {
          this.error = null;
          this.emit();
        }
        this.pollingError = null;
      } catch (e) {
        if (
          generation !== this.generation ||
          loop !== this.loop ||
          this.signal.aborted
        )
          return;
        failures++;
        if ((e as ApiError)?.detail === "list_not_found") {
          await this.handle(e, generation);
          return;
        }
        if (failures > 1) {
          this.error = e;
          this.pollingError = e;
          this.emit();
        }
        await this.delay(
          Math.max(
            (e as ApiError)?.retryAfterMs || 0,
            failures === 1 ? 1000 : 5000,
          ),
          this.pollAbort.signal,
        );
      }
    }
  }
  private delay(ms: number, signal: AbortSignal) {
    return new Promise<void>((resolve) => {
      const done = () => {
        clearTimeout(timer);
        signal.removeEventListener("abort", done);
        resolve();
      };
      const timer = setTimeout(done, ms);
      signal.addEventListener("abort", done, { once: true });
    });
  }
  async visibility(visible: boolean) {
    this.visible = visible;
    this.loop++;
    this.pollAbort.abort();
    this.pollAbort = new AbortController();
    if (visible) {
      const generation = this.generation;
      await this.loadMetadata();
      if (generation !== this.generation) return;
      await this.refresh();
      if (generation === this.generation && this.data && this.visible)
        void this.poll(generation, ++this.loop);
    }
  }
  async retry() {
    this.error = null;
    this.emit();
    await this.visibility(true);
  }
  async perform(
    action: (api: ApiClient, signal: AbortSignal) => Promise<unknown>,
    message = "saved",
    undo?: (api: ApiClient, signal: AbortSignal) => Promise<unknown>,
  ): Promise<boolean> {
    if (this.busy) return false;
    const generation = this.generation;
    const api = this.client;
    const signal = this.signal;
    this.busy = true;
    this.error = null;
    this.emit();
    try {
      const r = await action(api, signal);
      if (generation !== this.generation) return false;
      this.message = (r as { skipped?: number })?.skipped
        ? "duplicates"
        : message;
      if ((r as { photo_limit_reached?: boolean })?.photo_limit_reached)
        this.message = "photo_limit";
      this.undo = undo
        ? async () => {
            if (generation !== this.generation) return;
            await this.perform(undo, "restored");
          }
        : null;
      await this.refresh();
      return generation === this.generation;
    } catch (e) {
      if (generation === this.generation && !signal.aborted)
        await this.handle(e, generation);
      return false;
    } finally {
      if (generation === this.generation) {
        this.busy = false;
        this.emit();
      }
    }
  }
  add(text: string) {
    return this.perform(
      (api, s) => api.add({ text, author: this.prefs.author }, s),
      "added",
    );
  }
  toggle(item: Item) {
    return this.perform((api, s) =>
      api.patchItem(item.id, { done: !item.done }, s),
    );
  }
  edit(item: Item, text: string, persist?: boolean) {
    return this.perform((api, s) =>
      api.patchItem(
        item.id,
        { text, ...(persist === undefined ? {} : { persist }) },
        s,
      ),
    );
  }
  async transfer(
    item: Item,
    text: string,
    targetCode: string,
    persist?: boolean,
  ) {
    const target = this.prefs.memberships.find((m) => m.code === targetCode);
    if (!target || targetCode === this.prefs.activeCode) return false;
    const generation = this.generation;
    // getRandomValues also works on self-hosted HTTP origins where randomUUID
    // is unavailable. UUIDs make ambiguous network failures retryable.
    const bytes = crypto.getRandomValues(new Uint8Array(16));
    bytes[6] = (bytes[6] & 15) | 64;
    bytes[8] = (bytes[8] & 63) | 128;
    const operation = Array.from(bytes, (b) =>
      b.toString(16).padStart(2, "0"),
    ).join("");
    const success = await this.perform(
      async (api, signal) => {
        try {
          return await api.transfer(
            item,
            targetCode,
            text,
            persist,
            operation,
            signal,
          );
        } catch (error) {
          if (signal.aborted || error instanceof ApiError) throw error;
          // Retry the same operation ID once after a lost response.
          return await api.transfer(
            item,
            targetCode,
            text,
            persist,
            operation,
            signal,
          );
        }
      },
      "transferred",
      (api, signal) => api.undoTransfer(item.id, targetCode, operation, signal),
    );
    if (success && generation === this.generation) {
      this.messageTarget = target.name;
      this.emit();
    }
    return success;
  }
  remove(item: Item) {
    return this.perform(
      (api, s) => api.removeItem(item.id, s),
      "removed",
      async (api, s) => {
        const r = await api.add(
          {
            text: displayText(item),
            author: item.author,
            ...(item.photo ? { photo_id: item.photo.id } : {}),
          },
          s,
        );
        if (item.done && r.created[0])
          await api.patchItem(r.created[0].id, { done: true }, s);
      },
    );
  }
  rename(name: string) {
    return this.perform((api, s) => api.rename(name, s));
  }
  clearDone() {
    return this.perform((api, s) => api.clearDone(s), "cleared");
  }
  move(id: number, after: number | null) {
    return this.perform((api, s) => api.move(id, after, s));
  }
  reuse(photo: LibraryPhoto) {
    return this.perform(
      (api, s) => api.add({ photo_id: photo.id, author: this.prefs.author }, s),
      "added",
    );
  }
  renamePhoto(photo: LibraryPhoto, label: string) {
    return this.perform(
      (api, s) => api.renamePhoto(photo.id, label, s),
      "saved",
      (api, s) => api.renamePhoto(photo.id, photo.label, s),
    );
  }
  forgetPhoto(photo: LibraryPhoto) {
    return this.perform(
      (api, s) => api.forgetPhoto(photo.id, s),
      "removed",
      async (api, s) => {
        const live = this.data?.items.find((i) => i.photo?.id === photo.id);
        if (live) {
          await api.patchItem(live.id, { persist: true }, s);
          await api.renamePhoto(photo.id, photo.label, s);
        } else {
          const r = await api.add(
            { photo_id: photo.id, author: this.prefs.author },
            s,
          );
          const item = r.created[0];
          await api.patchItem(item.id, { text: photo.label, persist: true }, s);
          await api.removeItem(item.id, s);
        }
      },
    );
  }
  dispose() {
    this.reset();
    this.listeners.clear();
  }
}
