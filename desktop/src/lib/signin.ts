// 1.0.6: every "Sign in" prompt in the app goes to the ONE place for Google sign-in: Library › YouTube account.
import { toast } from "../components/common";
import { tr } from "./i18n";
import { nav } from "./nav";
import { player } from "./player";
import { startGoogleSignIn } from "./services";

/** Opens Library (shrinks the player first) and starts the Google sign-in there. */
export function goSignIn() {
  if (player.expanded) { if (document.fullscreenElement) document.exitFullscreen().catch(() => {}); player.expanded = false; player.emit(); }
  nav.tabTo("library");
  startGoogleSignIn().then((c) => { if (c) toast(tr("সাইন ইন হয়েছে", "Signed in")); });
}
