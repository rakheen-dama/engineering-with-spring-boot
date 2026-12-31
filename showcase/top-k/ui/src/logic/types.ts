// What the gateway answers (../../contracts/openapi). Fields the page doesn't use aren't listed.
export const WINDOWS = ["last-60-minutes", "today", "this-month", "ever"] as const;
export type Window = (typeof WINDOWS)[number];
export type State = "live" | "catching-up" | "stopped";
export type Status = "open" | "final" | "incomplete";
export type Kind = "hour" | "day" | "month";

export interface Row { rank: number; titleId: string; title: string | null; author: string | null; loans: number }
export interface Fact { key: string; text: string }
export interface Fresh { zone: string; computedAt: string; countedUpTo: string; serverTime: string; state: State }
export interface Board extends Fresh { window: Window; start: string | null; end: string | null; revision: number; loans: number; incomplete: boolean; waiting: number; titles: Row[]; facts: Fact[] }
export interface TitleWindow { window: Window; start: string | null; end: string | null; rank: number | null; loans: number | null }
export interface TitleDay { id: string; status: Status; rank: number | null; loans: number | null }
export interface Title extends Omit<Fresh, "computedAt"> { titleId: string; title: string | null; author: string | null; windows: TitleWindow[]; days: TitleDay[] }
export interface SheetHead { kind: Kind; id: string; start: string; end: string; openUntil: string; openUntilDay: string; status: Status; loans: number; cameInLater: number; revision: number }
export interface Sheets extends Fresh { revision: number; sheets: SheetHead[] }
export interface Sheet extends Fresh, SheetHead { titles: Row[] }
export interface Partition { partition: number; shard: number; position: number; end: number; waiting: number; countedUpTo: string; loansPerSecond: number; rowsPerSecond: number; held: boolean }
export interface SetAside { partition: number; firstOffset: number; lastOffset: number; deskId: string | null; loans: number; reason: "unreadable" | "refused-by-database"; at: string }
export interface Gap { partition: number; reason: "records-expired" | "log-shorter" | "topic-recreated"; fromOffset: number; toOffset: number | null; loanedFrom: string; loanedTo: string; noticedAt: string }
export interface Counting extends Fresh { revision: number; partitions: Partition[]; repeats: { requests: number; lastMinute: number }; setAside: { count: number; latest: SetAside[] }; gaps: { count: number; latest: Gap[] } }
export interface ComparedWindow { window: Window; titlesCompared: number; titlesNotListed: number; handedIn: number; counted: number; differ: number; differing: { titleId: string; handedIn: number; counted: number }[] }
export interface Comparison { id: number; status: "running" | "done" | "failed"; reason: "unsettled" | "not-counted-yet" | null; startedAt: string; finishedAt: string | null; countedUpTo: string | null; toHandIn: number; windows: ComparedWindow[] }
export interface Desks { ready: boolean; lending: { loansPerSecond: number }; loans: { lent: number; handedIn: number; toHandIn: number }; requests: { waiting: number; repeated: number }; van: { outOfReach: boolean; loansOnBoard: number }; line: { cut: boolean }; answersToLose: number; comparison: Comparison | null; serverTime: string }
export interface Meta { name: string; environment: string; jaegerUrl: string; lessonUrl: string; apiDocs: string; demo: boolean; countingRoom: boolean }
export interface Problem { status?: number; detail?: string; code?: string; errors?: { field: string; message: string }[] }
