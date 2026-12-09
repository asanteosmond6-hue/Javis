// A.R.V.E.N. private voice + brain server.
// Keep FISH_API_KEY, FISH_REFERENCE_ID and GROQ_API_KEY in the hosting provider's environment settings.
const http = require('node:http');
const fs = require('node:fs');
const path = require('node:path');

const PORT = Number(process.env.PORT || 3030);
const FISH_API_KEY = (process.env.FISH_API_KEY || '').trim();
const FISH_REFERENCE_ID = (process.env.FISH_REFERENCE_ID || '').trim();
// Per Fish Audio docs the model is sent as a request HEADER. 's3-pro-free' is the free developer tier.
const FISH_MODEL = (process.env.FISH_MODEL || 's3-pro-free').trim();
const FISH_TTS_URL = process.env.FISH_TTS_URL || 'https://api.fish.audio/v1/tts';

// Brain: any OpenAI-style chat endpoint. Defaults to Groq.
const GROQ_API_KEY = (process.env.GROQ_API_KEY || '').trim();
const BRAIN_MODEL = (process.env.BRAIN_MODEL || 'llama-3.3-70b-versatile').trim();
const BRAIN_URL = process.env.BRAIN_URL || 'https://api.groq.com/openai/v1/chat/completions';
const SYSTEM_PROMPT = process.env.BRAIN_SYSTEM_PROMPT ||
  'You are A.R.V.E.N., a calm, sharp, loyal personal AI assistant. Address the user as "Sir". ' +
  'Your replies are spoken aloud, so keep them short (1 to 3 sentences), plain text only, no markdown, no lists, no emojis. ' +
  'If you do not know something, say so instead of guessing.';

const ROOT = __dirname;

// Only these files are ever served, so server.js and package.json stay private.
const PUBLIC_FILES = {
  '/': ['index.html', 'text/html; charset=utf-8'],
  '/index.html': ['index.html', 'text/html; charset=utf-8']
};

function sendJson(res, status, obj) {
  res.writeHead(status, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' });
  res.end(JSON.stringify(obj));
}

// Reads a JSON body up to maxBytes. Resolves null if too large or invalid.
function readJson(req, maxBytes) {
  return new Promise(resolve => {
    let raw = '';
    let done = false;
    req.on('data', chunk => {
      if (done) return;
      raw += chunk;
      if (raw.length > maxBytes) { done = true; req.destroy(); resolve(null); }
    });
    req.on('end', () => {
      if (done) return;
      done = true;
      try { resolve(JSON.parse(raw || '{}')); } catch { resolve(null); }
    });
    req.on('error', () => { if (!done) { done = true; resolve(null); } });
  });
}

const server = http.createServer(async (req, res) => {
  const url = (req.url || '/').split('?')[0];

  // Safe status check: reports whether config exists, never the keys themselves.
  if (req.method === 'GET' && url === '/api/health') {
    return sendJson(res, 200, {
      ok: true,
      fishConfigured: Boolean(FISH_API_KEY && FISH_REFERENCE_ID),
      model: FISH_MODEL,
      brainConfigured: Boolean(GROQ_API_KEY),
      brainModel: BRAIN_MODEL
    });
  }

  // ---- Brain: POST /api/chat  { messages: [{role, content}, ...] }  ->  { reply } ----
  if (req.method === 'POST' && url === '/api/chat') {
    if (!GROQ_API_KEY) {
      return sendJson(res, 503, { error: 'Brain is not configured. Add GROQ_API_KEY in the server environment.' });
    }
    const body = await readJson(req, 20000);
    if (!body) return sendJson(res, 400, { error: 'Invalid or oversized request.' });

    const incoming = Array.isArray(body.messages) ? body.messages : [];
    const messages = incoming
      .filter(m => m && (m.role === 'user' || m.role === 'assistant') && typeof m.content === 'string' && m.content.trim())
      .slice(-12)
      .map(m => ({ role: m.role, content: m.content.trim().slice(0, 1000) }));

    if (!messages.length || messages[messages.length - 1].role !== 'user') {
      return sendJson(res, 400, { error: 'Send at least one user message, ending with the user.' });
    }

    try {
      const upstream = await fetch(BRAIN_URL, {
        method: 'POST',
        headers: { 'Authorization': `Bearer ${GROQ_API_KEY}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({
          model: BRAIN_MODEL,
          messages: [{ role: 'system', content: SYSTEM_PROMPT }, ...messages],
          temperature: 0.6,
          max_tokens: 300
        }),
        signal: AbortSignal.timeout(25000)
      });

      if (!upstream.ok) {
        const detail = await upstream.text();
        console.error('Brain error', upstream.status, detail.slice(0, 300));
        return sendJson(res, upstream.status === 401 ? 502 : upstream.status, {
          error: 'Brain request failed.',
          detail: detail.slice(0, 500)
        });
      }

      const data = await upstream.json();
      const reply = String(data && data.choices && data.choices[0] && data.choices[0].message && data.choices[0].message.content || '').trim();
      if (!reply) return sendJson(res, 502, { error: 'Brain returned an empty reply.' });
      return sendJson(res, 200, { reply });
    } catch (error) {
      console.error('Brain service error:', error && error.message);
      return sendJson(res, 500, { error: 'Brain service error.' });
    }
  }

  // ---- Voice: POST /api/tts  { text } -> audio/mpeg ----
  if (req.method === 'POST' && url === '/api/tts') {
    if (!FISH_API_KEY || !FISH_REFERENCE_ID) {
      return sendJson(res, 503, { error: 'Fish Audio is not configured. Check server environment variables.' });
    }

    let raw = '';
    let tooBig = false;
    req.on('data', chunk => {
      raw += chunk;
      if (raw.length > 12000) { tooBig = true; req.destroy(); }
    });

    req.on('end', async () => {
      if (tooBig) return;
      try {
        const body = JSON.parse(raw || '{}');
        const text = String(body.text || '').trim();

        if (!text || text.length > 1000) {
          return sendJson(res, 400, { error: 'Text must be between 1 and 1000 characters.' });
        }

        const upstream = await fetch(FISH_TTS_URL, {
          method: 'POST',
          headers: {
            'Authorization': `Bearer ${FISH_API_KEY}`,
            'Content-Type': 'application/json',
            'model': FISH_MODEL
          },
          body: JSON.stringify({ text, reference_id: FISH_REFERENCE_ID, format: 'mp3' })
        });

        if (!upstream.ok) {
          const detail = await upstream.text();
          console.error('Fish Audio error', upstream.status, detail.slice(0, 300));
          return sendJson(res, upstream.status, { error: 'Fish Audio request failed.', detail: detail.slice(0, 500) });
        }

        const audio = Buffer.from(await upstream.arrayBuffer());
        res.writeHead(200, { 'Content-Type': 'audio/mpeg', 'Cache-Control': 'no-store' });
        res.end(audio);
      } catch (error) {
        console.error('Voice service error:', error && error.message);
        if (!res.headersSent) sendJson(res, 500, { error: 'Voice service error.' });
      }
    });
    return;
  }

  const entry = req.method === 'GET' ? PUBLIC_FILES[url] : null;
  if (!entry) {
    res.writeHead(404, { 'Content-Type': 'text/plain' });
    return res.end('Not found');
  }
  fs.readFile(path.join(ROOT, entry[0]), (err, data) => {
    if (err) {
      res.writeHead(404, { 'Content-Type': 'text/plain' });
      return res.end('Not found');
    }
    res.writeHead(200, { 'Content-Type': entry[1] });
    res.end(data);
  });
});

process.on('unhandledRejection', err => console.error('Unhandled rejection:', err));

server.listen(PORT, '0.0.0.0', () => {
  console.log(`A.R.V.E.N. server listening on port ${PORT}`);
  console.log(FISH_API_KEY && FISH_REFERENCE_ID
    ? `Fish Audio configuration detected (model ${FISH_MODEL}).`
    : 'Fish Audio is not configured yet.');
  console.log(GROQ_API_KEY ? `Brain configuration detected (model ${BRAIN_MODEL}).` : 'Brain (GROQ_API_KEY) is not configured yet.');
});
