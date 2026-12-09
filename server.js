
// ============================================
// A.R.V.E.N. — PRIVATE VOICE + BRAIN SERVER
// Vyren Project
// ============================================
//
// Required environment variables:
// FISH_API_KEY
// FISH_REFERENCE_ID
// GROQ_API_KEY
//
// Optional:
// FISH_MODEL
// FISH_TTS_URL
// BRAIN_URL
// BRAIN_SYSTEM_PROMPT
//
// The Groq model is intentionally fixed in this
// file to prevent an old Render variable overriding it.

const http = require('node:http');
const fs = require('node:fs');
const path = require('node:path');

// ============================================
// SERVER CONFIGURATION
// ============================================

const PORT = Number(process.env.PORT || 3030);
const ROOT = __dirname;

// ============================================
// FISH AUDIO — VOICE ENGINE
// ============================================

const FISH_API_KEY = (process.env.FISH_API_KEY || '').trim();

const FISH_REFERENCE_ID =
  (process.env.FISH_REFERENCE_ID || '').trim();

const FISH_MODEL =
  (process.env.FISH_MODEL || 's3-pro-free').trim();

const FISH_TTS_URL =
  process.env.FISH_TTS_URL ||
  'https://api.fish.audio/v1/tts';

// ============================================
// GROQ — A.R.V.E.N. BRAIN
// ============================================

const GROQ_API_KEY =
  (process.env.GROQ_API_KEY || '').trim();

// Fixed model: Render's old BRAIN_MODEL variable
// can no longer override this setting.
const BRAIN_MODEL = 'openai/gpt-oss-120b';

const BRAIN_URL =
  process.env.BRAIN_URL ||
  'https://api.groq.com/openai/v1/chat/completions';

const SYSTEM_PROMPT =
  process.env.BRAIN_SYSTEM_PROMPT ||
  'You are A.R.V.E.N., Adaptive Reasoning & Virtual Executive Network. ' +
  'You are an intelligent, analytical, composed and witty personal AI assistant. ' +
  'Your personality is confident, precise, slightly dry and respectful. ' +
  'Always address your user as Sir. ' +
  'Be helpful, thoughtful and conversational. ' +
  'Your replies are spoken aloud, so keep normal replies concise. ' +
  'Use plain text without unnecessary markdown or emojis. ' +
  'Never pretend to have performed an action you have not performed. ' +
  'If you do not know something, say so rather than guessing.';

// ============================================
// PUBLIC FILES
// ============================================

const PUBLIC_FILES = {
  '/': ['index.html', 'text/html; charset=utf-8'],
  '/index.html': ['index.html', 'text/html; charset=utf-8']
};

// ============================================
// RESPONSE HELPERS
// ============================================

function sendJson(res, status, obj) {
  if (res.headersSent) return;

  res.writeHead(status, {
    'Content-Type': 'application/json',
    'Cache-Control': 'no-store'
  });

  res.end(JSON.stringify(obj));
}

function readJson(req, maxBytes) {
  return new Promise(resolve => {
    let raw = '';
    let done = false;

    req.on('data', chunk => {
      if (done) return;

      raw += chunk;

      if (raw.length > maxBytes) {
        done = true;
        req.destroy();
        resolve(null);
      }
    });

    req.on('end', () => {
      if (done) return;

      done = true;

      try {
        resolve(JSON.parse(raw || '{}'));
      } catch {
        resolve(null);
      }
    });

    req.on('error', () => {
      if (!done) {
        done = true;
        resolve(null);
      }
    });
  });
}

// ============================================
// MAIN SERVER
// ============================================

const server = http.createServer(async (req, res) => {
  const url = (req.url || '/').split('?')[0];

  // ==========================================
  // HEALTH CHECK
  // ==========================================

  if (req.method === 'GET' && url === '/api/health') {
    return sendJson(res, 200, {
      ok: true,

      fishConfigured: Boolean(
        FISH_API_KEY && FISH_REFERENCE_ID
      ),

      model: FISH_MODEL,

      brainConfigured: Boolean(GROQ_API_KEY),

      brainModel: BRAIN_MODEL
    });
  }

  // ==========================================
  // A.R.V.E.N. BRAIN
  // POST /api/chat
  // ==========================================

  if (req.method === 'POST' && url === '/api/chat') {

    if (!GROQ_API_KEY) {
      return sendJson(res, 503, {
        error: 'Brain is not configured.'
      });
    }

    const body = await readJson(req, 20000);

    if (!body) {
      return sendJson(res, 400, {
        error: 'Invalid or oversized request.'
      });
    }

    const incoming = Array.isArray(body.messages)
      ? body.messages
      : [];

    const messages = incoming
      .filter(m =>
        m &&
        (m.role === 'user' || m.role === 'assistant') &&
        typeof m.content === 'string' &&
        m.content.trim()
      )
      .slice(-12)
      .map(m => ({
        role: m.role,
        content: m.content.trim().slice(0, 1000)
      }));

    if (
      !messages.length ||
      messages[messages.length - 1].role !== 'user'
    ) {
      return sendJson(res, 400, {
        error: 'Send at least one user message, ending with the user.'
      });
    }

    try {
      const upstream = await fetch(BRAIN_URL, {
        method: 'POST',

        headers: {
          'Authorization': `Bearer ${GROQ_API_KEY}`,
          'Content-Type': 'application/json'
        },

        body: JSON.stringify({
          model: BRAIN_MODEL,

          messages: [
            {
              role: 'system',
              content: SYSTEM_PROMPT
            },
            ...messages
          ],

          max_completion_tokens: 500
        }),

        signal: AbortSignal.timeout(25000)
      });

      if (!upstream.ok) {
        const detail = await upstream.text();

        console.error(
          'A.R.V.E.N. Brain Error:',
          upstream.status,
          detail.slice(0, 500)
        );

        return sendJson(res, upstream.status === 401 ? 502 : upstream.status, {
          error: 'Brain request failed.',
          detail: detail.slice(0, 500),
          model: BRAIN_MODEL
        });
      }

      const data = await upstream.json();

      const reply = String(
        data &&
        data.choices &&
        data.choices[0] &&
        data.choices[0].message &&
        data.choices[0].message.content || ''
      ).trim();

      if (!reply) {
        return sendJson(res, 502, {
          error: 'Brain returned an empty reply.'
        });
      }

      console.log('A.R.V.E.N. Brain response successful.');

      return sendJson(res, 200, {
        reply,
        model: BRAIN_MODEL
      });

    } catch (error) {

      console.error(
        'Brain service error:',
        error && error.message
      );

      return sendJson(res, 500, {
        error: 'Brain service error.'
      });
    }
  }

  // ==========================================
  // FISH AUDIO — TEXT TO SPEECH
  // POST /api/tts
  // ==========================================

  if (req.method === 'POST' && url === '/api/tts') {

    if (!FISH_API_KEY || !FISH_REFERENCE_ID) {
      return sendJson(res, 503, {
        error: 'Fish Audio is not configured.'
      });
    }

    const body = await readJson(req, 12000);

    if (!body) {
      return sendJson(res, 400, {
        error: 'Invalid or oversized request.'
      });
    }

    const text = String(body.text || '').trim();

    if (!text || text.length > 1000) {
      return sendJson(res, 400, {
        error: 'Text must be between 1 and 1000 characters.'
      });
    }

    try {
      const upstream = await fetch(FISH_TTS_URL, {
        method: 'POST',

        headers: {
          'Authorization': `Bearer ${FISH_API_KEY}`,
          'Content-Type': 'application/json',
          'model': FISH_MODEL
        },

        body: JSON.stringify({
          text,
          reference_id: FISH_REFERENCE_ID,
          format: 'mp3'
        }),

        signal: AbortSignal.timeout(30000)
      });

      if (!upstream.ok) {
        const detail = await upstream.text();

        console.error(
          'Fish Audio Error:',
          upstream.status,
          detail.slice(0, 300)
        );

        return sendJson(res, upstream.status, {
          error: 'Fish Audio request failed.',
          detail: detail.slice(0, 500)
        });
      }

      const audio = Buffer.from(
        await upstream.arrayBuffer()
      );

      res.writeHead(200, {
        'Content-Type': 'audio/mpeg',
        'Cache-Control': 'no-store'
      });

      return res.end(audio);

    } catch (error) {

      console.error(
        'Voice service error:',
        error && error.message
      );

      return sendJson(res, 500, {
        error: 'Voice service error.'
      });
    }
  }

  // ==========================================
  // SECURE FRONTEND FILE SERVING
  // ==========================================

  const entry =
    req.method === 'GET'
      ? PUBLIC_FILES[url]
      : null;

  if (!entry) {
    res.writeHead(404, {
      'Content-Type': 'text/plain'
    });

    return res.end('Not found');
  }

  fs.readFile(
    path.join(ROOT, entry[0]),
    (err, data) => {

      if (err) {
        res.writeHead(404, {
          'Content-Type': 'text/plain'
        });

        return res.end('Not found');
      }

      res.writeHead(200, {
        'Content-Type': entry[1],
        'Cache-Control': 'no-cache'
      });

      res.end(data);
    }
  );
});

// ============================================
// ERROR HANDLING
// ============================================

process.on('unhandledRejection', error => {
  console.error(
    'Unhandled rejection:',
    error
  );
});

// ============================================
// START SERVER
// ============================================

server.listen(PORT, '0.0.0.0', () => {

  console.log('====================================');
  console.log('A.R.V.E.N. SERVER ONLINE');
  console.log('====================================');

  console.log(`Listening on port ${PORT}`);

  console.log(
    FISH_API_KEY && FISH_REFERENCE_ID
      ? `Fish Audio configured (${FISH_MODEL}).`
      : 'Fish Audio not configured.'
  );

  console.log(
    GROQ_API_KEY
      ? `Brain configured (${BRAIN_MODEL}).`
      : 'Brain API key not configured.'
  );

  console.log('====================================');
});
    
