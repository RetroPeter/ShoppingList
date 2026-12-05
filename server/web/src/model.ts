export interface PhotoRef {
  id: number;
  name: string;
  thumb: boolean;
}
export interface Item {
  id: number;
  text: string;
  emoji: string | null;
  created_at: number;
  author: string | null;
  done: boolean;
  photo: PhotoRef | null;
}
export interface LibraryPhoto extends PhotoRef {
  label: string;
  created_at: number;
}
export interface ListData {
  name: string;
  items: Item[];
  photos: LibraryPhoto[];
  revision: number;
}
export interface Info {
  version: string;
  api_url: string | null;
  share_url: string | null;
  privacy: { hash: string } | null;
  words_hash: string;
}
export interface Word {
  word: string;
  emoji: string;
}
export interface Membership {
  code: string;
  name: string;
}
export type Language = "de" | "en";
export interface Preferences {
  version: 1;
  author: string;
  language: Language;
  memberships: Membership[];
  activeCode: string | null;
  recentEmojis: string[];
  privacyHash: string | null;
}
export interface AddResult {
  created: Item[];
  skipped: number;
  revision: number;
  photo_limit_reached?: boolean;
}
export interface EmojiEntry {
  emoji: string;
  group: string;
  [key: string]: unknown;
}
export function displayText(item: Item): string {
  return [item.emoji, item.text].filter(Boolean).join(" ");
}
export interface BundleList {
  code: string;
  name: string;
}
