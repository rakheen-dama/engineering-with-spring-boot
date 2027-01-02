// contracts/openapi/public-api.yaml, as the page reads it.

export interface Fact { key: string; text: string }
export interface Meta { app: string; name: string; environment: string; jaegerUrl: string; temporalUrl: string; lessonUrl: string; apiDocs: string; demo: boolean; people: { id: string; name: string }[] }
export interface Problem { title?: string; status?: number; detail?: string; code?: string; errors?: { field: string; message: string }[]; service?: string; missing?: number[] }

export interface Person { id: string; name: string; followers: number; following: number; popular: boolean; followedByMe: boolean }

export type Kind = "photo" | "video";
export interface Picture { width: number; height: number; webpUrl: string; jpegUrl: string }
export interface Video { playlistUrl: string; seconds: number; sound: boolean; qualities: { name: string; width: number; height: number; bitsPerSecond: number }[] }
export interface Post { id: string; authorId: string; caption: string; kind: Kind; createdAt: string; width: number; height: number; preview: string; pictures: Picture[]; video: Video | null }
export interface FeedPage { items: Post[]; nextCursor: string | null; partial: boolean; missing: "popular-accounts" | "older-posts" | null; source: "stored" | "built"; revision: number; facts: Fact[] }
export interface Newest { items: { postId: string; authorId: string }[]; revision: number; partial: boolean }
export interface PostsPage { items: Post[]; nextCursor: string | null; total: number | null; facts: Fact[] }
export interface Copies { copies: number; parts: number; popular: boolean; facts: Fact[] }

export interface NewDraft { kind: Kind; caption: string; sizeBytes: number; fingerprint: string }
export type DraftStatus = "uploading" | "finishing" | "uploaded" | "processing" | "posted" | "refused";
export interface Draft {
  id: string; kind: Kind; status: DraftStatus; caption: string; sizeBytes: number; createdAt: string; upload: { parts: number; stored: number } | null; refusal: { reason: string; text: string } | null;
  postId: string | null; version: number; facts: Fact[];
}
export interface Limits { photoBytes: number; videoBytes: number; videoSeconds: number; captionCharacters: number; uploads: number }
export interface Drafts { limits: Limits; items: Draft[] }
export interface Upload { draftId: string; sizeBytes: number; fingerprint: string; partBytes: number; parts: number; stored: number[]; missing: number[] }
export interface Addresses { items: { part: number; url: string }[]; expiresAt: string }
export interface Steps {
  step: "waiting" | "checking" | "cutting" | "making" | "publishing" | "finished"; pieces: { total: number; done: number; tries: number } | null;
  trouble: { what: "storage" | "post-service"; nextTryAt: string | null } | null; facts: Fact[];
}
