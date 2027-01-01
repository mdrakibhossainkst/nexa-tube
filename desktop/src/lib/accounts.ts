// YouTube accounts (owner request 2026-12-31): like YouTube — the first account
// signed in on this device continues automatically every time NexaTube opens
// (no login press), and tapping the profile picture switches to another saved
// account. Pure list operations so tools/accounts.test.mjs can run them under node;
// services.ts wraps these with the saved store and the Google sign-in window.

/** One signed-in YouTube account. The active one's cookie is what every account request uses. */
export interface YtAccount { id: string; name: string; handle: string | null; photo: string | null; cookie: string; added: number; email?: string | null }
export interface AccountInfo { name: string; handle: string | null; photo: string | null; email?: string | null }

/** "continue": Google's passive sign-in — an account Google still remembers on this
 *  device continues by itself, no password. "add": Google's account chooser — pick
 *  a remembered account with one tap, or use another account. */
export type SignInMode = "continue" | "add";

/** Which sign-in to open: adding to saved accounts shows the chooser (so another
 *  account can really be picked); with none saved, continue automatically. */
export function signInMode(savedCount: number, intent?: SignInMode): SignInMode {
  return intent ?? (savedCount > 0 ? "add" : "continue");
}

/** First-signed-in first (stable for equal times). */
export function sortAccounts(list: YtAccount[]): YtAccount[] {
  return list.map((a, i) => [a, i] as const).sort((x, y) => x[0].added - y[0].added || x[1] - y[1]).map(([a]) => a);
}

/** On every start the FIRST account signed in on this device is the active one,
 *  automatically — switching from the profile picture lasts for that session. */
export function activeOnStart(list: YtAccount[]): string {
  return sortAccounts(list)[0]?.id ?? "";
}

/** A sign-in finished: refresh the same account when it is already saved (it keeps
 *  its place, so the first account stays first), otherwise append it. The account
 *  just signed in becomes active for this session. */
export function upsertAccount(list: YtAccount[], info: AccountInfo | null, cookie: string, now: number, newId: string): { list: YtAccount[]; acc: YtAccount } {
  const same = info ? list.find((a) => (info.handle && a.handle === info.handle) || (!info.handle && a.name === info.name && a.photo === info.photo)) : undefined;
  if (same) {
    const acc = { ...same, cookie, name: info!.name, handle: info!.handle, photo: info!.photo, email: info!.email ?? same.email ?? null };
    return { list: sortAccounts(list.map((a) => (a.id === same.id ? acc : a))), acc };
  }
  const acc: YtAccount = { id: newId, name: info?.name ?? "", handle: info?.handle ?? null, photo: info?.photo ?? null, cookie, added: now, email: info?.email ?? null };
  return { list: sortAccounts([...list, acc]), acc };
}

/** Remove one saved account (sign it out of NexaTube). Removing the active one
 *  makes the first remaining account active; removing another changes nothing else. */
export function removeAccount(list: YtAccount[], active: string, id: string): { list: YtAccount[]; active: string } {
  const next = sortAccounts(list.filter((a) => a.id !== id));
  return { list: next, active: active === id ? next[0]?.id ?? "" : active };
}
