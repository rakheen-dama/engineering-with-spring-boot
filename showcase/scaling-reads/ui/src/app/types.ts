import type { Fact } from "./api";

// The JSON the app's /api returns.

export interface Meta {
  app: string;
  environment: string;
  jaegerUrl: string;
  lessonUrl: string;
  apiDocs: string;
  demoVisitors: boolean;
  shoppers: string[];
  copies: number;
  cacheSeconds: number;
}
export interface SystemHealth {
  status: "UP" | "DEGRADED";
  services: Record<string, "UP" | "DOWN" | "AWAY">;
}

export interface Category {
  id: number;
  slug: string;
  name: string;
}
export interface ListRow {
  id: number;
  name: string;
  price: number;
  category: string;
  rating: number;
  reviews: number;
  version: number;
}
export interface Products {
  products: ListRow[];
  next: string | null;
  facts: Fact[];
}

export interface Review {
  id: number;
  shopper: string;
  rating: number;
  comment: string;
  createdAt: string;
  editedAt: string | null;
}
export interface ProductPage {
  id: number;
  sku: string;
  name: string;
  description: string;
  price: number;
  category: string;
  rating: number;
  reviews: number;
  version: number;
  newest: Review[];
}
export interface Product {
  product: ProductPage;
  served: { from: "cache" | "waited" | "rebuilt"; copy: number; redisAway: boolean; queries: number };
  facts: Fact[];
}
export interface ReviewSaved {
  review: Review;
  rating: number;
  reviews: number;
  version: number;
  showsEverywhere: boolean;
  facts: Fact[];
}
export interface PriceChanged {
  id: number;
  price: number;
  version: number;
  showsEverywhere: boolean;
  facts: Fact[];
}
export interface Copies {
  redisAway: boolean;
  copies: { copy: number; holds: "page" | "mark" | "nothing"; version: number; builtBy: string | null; secondsLeft: number }[];
}

// The demo visitors (outside the product)
export type Told = "cache" | "waited" | "rebuilt" | "busy" | "error";
export interface Run {
  id: string;
  scenario: "at-once" | "stream";
  productId: number;
  reads: number;
  done: boolean;
  answered: number;
  told: Record<Told, number>;
  copies: Record<string, number>;
  versions: Record<string, number>;
  instances: Record<string, number>;
  reviews: number;
  reviewsConfirmed: number;
  olderThanConfirmed: number;
  errors: Record<string, number>;
}
