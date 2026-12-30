// Shared by the service worker and the extension's own pages.
export const GEMINI = 'https://generativelanguage.googleapis.com';
export const DOWNLOADS = 'https://raw.githubusercontent.com/cybermusa/VideoStudio/downloads/';

export const SOURCES = [
  ['', 'অটো (নিজে বুঝে নেবে)'], ['hi', 'হিন্দি (Hindi)'], ['en', 'ইংলিশ (English)'], ['ko', 'কোরিয়ান (Korean)'],
  ['ja', 'জাপানিজ (Japanese)'], ['zh', 'চাইনিজ (Chinese)'], ['ta', 'তামিল (Tamil)'], ['te', 'তেলুগু (Telugu)'],
  ['ml', 'মালায়ালাম (Malayalam)'], ['kn', 'কন্নড় (Kannada)'], ['ur', 'উর্দু (Urdu)'], ['tr', 'তুর্কি (Turkish)'],
  ['ar', 'আরবি (Arabic)'], ['es', 'স্প্যানিশ (Spanish)'], ['fr', 'ফ্রেঞ্চ (French)'], ['de', 'জার্মান (German)'],
  ['it', 'ইতালিয়ান (Italian)'], ['pt', 'পর্তুগিজ (Portuguese)'], ['ru', 'রাশিয়ান (Russian)'], ['th', 'থাই (Thai)'],
  ['id', 'ইন্দোনেশিয়ান (Indonesian)'], ['bn', 'বাংলা (Bangla)'],
];
export const TARGETS = [['bn', 'বাংলা'], ['en', 'English']];
export const label = (list, code) => list.find(([c]) => c === code)?.[1].split(' (')[0] ?? code;

/** size: pixels on a video 1280 wide. pos: height above the bottom edge, as a share of the video. */
export const DEFAULTS = { key: '', source: '', target: 'bn', lines: 2, size: 34, shadow: 5, showOriginal: false, pos: 0.1 };
export const LOOK = ['lines', 'size', 'shadow', 'showOriginal', 'pos'];
export const pick = (from, names) => Object.fromEntries(names.map(n => [n, from[n]]));
export const load = () => chrome.storage.local.get(DEFAULTS);
export const save = values => chrome.storage.local.set(values);

/** 'good', 'bad' or 'unknown'. Asks for the model list: free, and only answered for a valid key. */
export async function checkKey(key, base = GEMINI) {
  try {
    const answer = await fetch(`${base}/v1beta/models?pageSize=1`, { headers: { 'x-goog-api-key': key }, signal: AbortSignal.timeout(10_000) });
    return answer.ok ? 'good' : [400, 401, 403].includes(answer.status) ? 'bad' : 'unknown';
  } catch (e) {
    return /[^\x20-\x7e]/.test(key) ? 'bad' : 'unknown'; // such characters cannot be part of a key
  }
}
