// History, kept in this browser only.
const request = r => new Promise((ok, no) => { r.onsuccess = () => ok(r.result); r.onerror = () => no(r.error); });

let opened;
function open() {
  return opened ??= request(Object.assign(indexedDB.open('history', 1), {
    onupgradeneeded: e => {
      e.target.result.createObjectStore('sessions', { keyPath: 'id', autoIncrement: true });
      e.target.result.createObjectStore('lines', { keyPath: 'id', autoIncrement: true }).createIndex('session', 'session');
    },
  }));
}
async function stores(mode, use) {
  const t = (await open()).transaction(['sessions', 'lines'], mode);
  const done = new Promise((ok, no) => { t.oncomplete = ok; t.onabort = t.onerror = () => no(t.error); });
  const result = await use(t.objectStore('sessions'), t.objectStore('lines'));
  await done;
  return result;
}

export const newSession = (title, languages) => stores('readwrite', s => request(s.add({ title, languages, startedAt: Date.now(), count: 0 })));
export const addLine = (session, original, translated) => stores('readwrite', async (s, l) => {
  const info = await request(s.get(session));
  if (!info) return; // deleted while it was running
  s.put({ ...info, count: info.count + 1 });
  l.add({ session, at: Date.now(), original, translated });
});
/** Newest first, without the ones where nothing was said. */
export const sessions = async () => (await stores('readonly', s => request(s.getAll()))).filter(s => s.count).reverse();
export const linesOf = id => stores('readonly', (s, l) => request(l.index('session').getAll(id)));
export const removeSession = id => stores('readwrite', async (s, l) => {
  s.delete(id);
  for (const key of await request(l.index('session').getAllKeys(id))) l.delete(key);
});
export const removeAll = () => stores('readwrite', (s, l) => { s.clear(); l.clear(); });
