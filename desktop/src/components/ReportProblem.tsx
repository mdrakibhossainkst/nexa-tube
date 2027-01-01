import { useEffect, useRef, useState } from "react";
import { Icon } from "./Icon";
import { Dialog, toast } from "./common";
import { tr, num } from "../lib/i18n";
import { appInfo, http } from "../lib/bridge";

// Report a problem: a visible sidebar / phone top-bar entry (never buried in Settings)
// opening this form. The report goes to the NexaTube stats worker's /reports endpoint.
// Central report system (master dashboard Waiting list + owner notifications).
const REPORT_URL = "https://nexasoftwarehub.pages.dev/api/report";
// Screenshot storage (central system has no screenshot field).
const SHOT_URL = "https://nexatube-stats.nexa-tg-drive.workers.dev/reports";
const MAX_SCREENSHOT_CHARS = 900_000; // data-URL length cap for the attached screenshot

let openSet: ((open: boolean) => void) | null = null;
export function openReportProblem() { openSet?.(true); }

function detectPlatform(os: string): string {
  if (["windows", "macos", "linux", "ios"].includes(os)) return os;
  const ua = navigator.userAgent || "";
  if (/iPhone|iPad|iPod/i.test(ua)) return "ios";
  if (/Windows/i.test(ua)) return "windows";
  if (/Mac/i.test(ua)) return "macos";
  return "linux";
}

/** Downscale a picked image on a canvas to a JPEG data URL of at most 900k characters. */
async function downscaleToJpeg(file: File): Promise<string> {
  let bmp: ImageBitmap | null = null;
  try { bmp = await createImageBitmap(file, { imageOrientation: "from-image" } as ImageBitmapOptions); }
  catch { try { bmp = await createImageBitmap(file); } catch { bmp = null; } }
  let img: HTMLImageElement | null = null;
  if (!bmp) {
    const url = URL.createObjectURL(file);
    try {
      img = await new Promise<HTMLImageElement>((res, rej) => {
        const i = new Image(); i.onload = () => res(i); i.onerror = () => rej(new Error("image")); i.src = url;
      });
    } finally { /* revoked after drawing below via the same url */ setTimeout(() => URL.revokeObjectURL(url), 0); }
  }
  const sw = bmp ? bmp.width : img!.naturalWidth;
  const sh = bmp ? bmp.height : img!.naturalHeight;
  if (!sw || !sh) throw new Error("image");
  let maxDim = 1440;
  for (;;) {
    const scale = Math.min(1, maxDim / Math.max(sw, sh));
    const canvas = document.createElement("canvas");
    canvas.width = Math.max(1, Math.round(sw * scale));
    canvas.height = Math.max(1, Math.round(sh * scale));
    const ctx = canvas.getContext("2d");
    if (!ctx) throw new Error("canvas");
    ctx.fillStyle = "#fff"; ctx.fillRect(0, 0, canvas.width, canvas.height); // JPEG has no transparency
    ctx.drawImage(bmp ?? img!, 0, 0, canvas.width, canvas.height);
    for (const q of [0.85, 0.75, 0.65, 0.55, 0.45]) {
      const dataUrl = canvas.toDataURL("image/jpeg", q);
      if (dataUrl.length <= MAX_SCREENSHOT_CHARS) { bmp?.close(); return dataUrl; }
    }
    if (maxDim <= 320) { bmp?.close(); return canvas.toDataURL("image/jpeg", 0.4); }
    maxDim = Math.round(maxDim * 0.75);
  }
}

export function ReportProblemHost() {
  const [open, setOpen] = useState(false);
  const [desc, setDesc] = useState("");
  const [contact, setContact] = useState("");
  const [shot, setShot] = useState<string | null>(null);
  const [shotName, setShotName] = useState("");
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const [sentId, setSentId] = useState<string | null>(null);
  const fileRef = useRef<HTMLInputElement>(null);

  useEffect(() => { openSet = setOpen; return () => { openSet = null; }; }, []);
  useEffect(() => {
    if (!open) return;
    const k = (e: KeyboardEvent) => { if (e.key === "Escape" && !busy) setOpen(false); };
    window.addEventListener("keydown", k);
    return () => window.removeEventListener("keydown", k);
  }, [open, busy]);

  if (!open) return null;
  const close = () => { if (!busy) setOpen(false); };
  const reset = () => { setDesc(""); setContact(""); setShot(null); setShotName(""); setErr(null); setSentId(null); };

  const pick = async (f: File | undefined) => {
    if (!f) return;
    setErr(null);
    try { setShot(await downscaleToJpeg(f)); setShotName(f.name); }
    catch { setShot(null); setShotName(""); setErr(tr("এই ছবিটি নেওয়া যায়নি — অন্য একটি স্ক্রিনশট বেছে নিন।", "That image could not be used — please choose another screenshot.")); }
  };

  const submit = async () => {
    const description = desc.trim();
    if (!description || busy) return;
    setBusy(true); setErr(null);
    try {
      const info = await appInfo().catch(() => null);
      const platform = detectPlatform(info?.os ?? "");
      if (shot) {
        // Best effort: keep the screenshot in NexaTube's own report store.
        http("POST", SHOT_URL,
          { "Content-Type": "application/json", "User-Agent": `NexaTube/${info?.version ?? ""}` },
          JSON.stringify({ source: "app", platform, app_version: info?.version ?? "", description, screenshot: shot, contact: contact.trim() || null })
        ).catch(() => undefined);
      }
      const r = await http("POST", REPORT_URL,
        { "Content-Type": "application/json", "User-Agent": `NexaTube/${info?.version ?? ""}` },
        JSON.stringify({
          source: "nexatube-app",
          message: description,
          contact: contact.trim() || undefined,
          version: info?.version ?? "",
          platform,
        }));
      let j: any = null;
      try { j = JSON.parse(r.body); } catch { /* not JSON */ }
      if (r.status >= 200 && r.status < 300 && j?.ok) {
        setSentId(j.id != null ? String(j.id) : "");
        toast(tr("রিপোর্ট পাঠানো হয়েছে। ধন্যবাদ!", "Report sent. Thank you!"));
      } else {
        setErr(tr("রিপোর্ট পাঠানো যায়নি — ইন্টারনেট দেখে আবার চেষ্টা করুন।", "The report could not be sent — check your internet and try again."));
      }
    } catch {
      setErr(tr("রিপোর্ট পাঠানো যায়নি — ইন্টারনেট দেখে আবার চেষ্টা করুন।", "The report could not be sent — check your internet and try again."));
    }
    setBusy(false);
  };

  return (
    <Dialog onClose={close}>
      <div className="rp" data-testid="report-dialog" role="dialog" aria-label={tr("সমস্যা জানান", "Report a problem")}>
        <h2><Icon name="bug" size={24} />{tr("সমস্যা জানান", "Report a problem")}</h2>
        {sentId !== null ? <>
          <div className="rp-done"><Icon name="check" size={28} />
            <div>
              <div className="rp-done-t">{tr("রিপোর্ট পাঠানো হয়েছে। ধন্যবাদ!", "Report sent. Thank you!")}</div>
              {sentId && <div className="rp-done-s">{tr("রিপোর্ট নম্বর: ", "Report number: ")}{num(sentId)}</div>}
            </div>
          </div>
          <div className="btns"><button className="btn primary" onClick={() => { reset(); setOpen(false); }}>{tr("বন্ধ করুন", "Close")}</button></div>
        </> : <>
          <p>{tr("কী সমস্যা হচ্ছে লিখুন। স্ক্রিনশট থাকলে যোগ করলে বুঝতে সহজ হবে।", "Tell us what went wrong. Adding a screenshot, if you have one, helps us understand it.")}</p>
          <label className="rp-label" htmlFor="rp-desc">{tr("সমস্যার বিবরণ *", "Problem description *")}</label>
          <textarea id="rp-desc" className="rp-input rp-text" data-testid="report-desc" rows={5} autoFocus
            placeholder={tr("যেমন: ভিডিও চালালে কালো স্ক্রিন আসে…", "For example: the screen stays black when I play a video…")}
            value={desc} onChange={(e) => setDesc(e.target.value)} />
          <label className="rp-label">{tr("স্ক্রিনশট (ঐচ্ছিক)", "Screenshot (optional)")}</label>
          <input ref={fileRef} type="file" accept="image/*" hidden data-testid="report-file"
            onChange={(e) => { pick(e.target.files?.[0]); e.target.value = ""; }} />
          {shot ? (
            <div className="rp-shot">
              <img src={shot} alt="" />
              <span className="grow">{shotName || tr("স্ক্রিনশট যোগ হয়েছে", "Screenshot attached")}</span>
              <button className="btn" onClick={() => { setShot(null); setShotName(""); }}>{tr("সরান", "Remove")}</button>
            </div>
          ) : (
            <button className="btn rp-pick" onClick={() => fileRef.current?.click()}>
              <Icon name="import" />{tr("স্ক্রিনশট বেছে নিন", "Choose a screenshot")}
            </button>
          )}
          <label className="rp-label" htmlFor="rp-contact">{tr("যোগাযোগ (ঐচ্ছিক)", "Contact (optional)")}</label>
          <input id="rp-contact" className="rp-input" data-testid="report-contact" type="text"
            placeholder={tr("ইমেইল বা ফোন নম্বর — উত্তর চাইলে", "Email or phone number — if you want a reply")}
            value={contact} onChange={(e) => setContact(e.target.value)} />
          {err && <p className="rp-err" role="alert">{err}</p>}
          <div className="btns">
            <button className="btn" onClick={close} disabled={busy}>{tr("বাতিল", "Cancel")}</button>
            <button className="btn primary" data-testid="report-submit" disabled={!desc.trim() || busy} onClick={submit}>
              <Icon name="send" />{busy ? tr("পাঠানো হচ্ছে…", "Sending…") : tr("রিপোর্ট পাঠান", "Send report")}
            </button>
          </div>
        </>}
      </div>
    </Dialog>
  );
}
