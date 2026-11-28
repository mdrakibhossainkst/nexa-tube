import { settings } from "./store";

/** Bengali / English text. English is the default for everyone; Bengali is a Settings option. */
export const tr = (bn: string, en: string) => (settings.value.language === "bn" ? bn : en);

const BN_DIGITS = "০১২৩৪৫৬৭৮৯";
export const num = (s: string | number) => (settings.value.language === "bn" ? String(s).replace(/[0-9]/g, (d) => BN_DIGITS[+d]) : String(s));
