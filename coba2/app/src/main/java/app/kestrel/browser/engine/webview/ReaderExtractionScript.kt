package app.kestrel.browser.engine.webview

/**
 * Skrip ekstraksi Reader Mode: read-only IIFE yang dieksekusi via `WebView.evaluateJavascript`.
 *
 * Invarian keamanan:
 * - Nol `@JavascriptInterface`, nol WebView kedua, nol mutasi DOM.
 * - Tidak pernah memanggil fetch/XHR, tidak membaca document.cookie/localStorage/sessionStorage.
 * - Hanya membaca `textContent` (bukan `innerHTML`) dan atribut meta publik.
 * - Melewati elemen sensitif/noise: script, style, noscript, svg, iframe, form, input, textarea,
 *   select, button, nav, footer, header, aside (plus template/media/canvas).
 * - Membatasi diri di dalam JS: maks 400 blok, 1.200 karakter per blok, dan payload JSON
 *   internal maks 88.000 karakter (dihitung dari panjang JSON ter-escape, bukan panjang
 *   teks mentah) agar encoding JSON lapis kedua oleh WebView tetap di bawah batas parser.
 * - Seluruh kegagalan dibungkus try/catch dan mengembalikan null.
 *
 * Hasil: JSON.stringify({ title, byline, siteName, blocks: [{ t, c }] }) atau null.
 */
object ReaderExtractionScript {
    val SCRIPT: String = """
        (function () {
          try {
            if (typeof document === 'undefined' || !document) return null;
            if (typeof location === 'undefined' || !location) return null;
            var protocol = location.protocol;
            if (protocol !== 'http:' && protocol !== 'https:') return null;
            var body = document.body;
            if (!body) return null;

            var MAX_BLOCKS = 400;
            var MAX_BLOCK_CHARS = 1200;
            var MAX_PAYLOAD_CHARS = 88000;
            var MAX_BLOCK_BUDGET_CHARS = 84000;
            var MIN_TEXT_CHARS = 180;
            var MAX_SCAN_NODES = 4000;
            var BLOCK_SELECTOR = 'h2, h3, p, li, blockquote';
            var SKIP = {
              SCRIPT: 1, STYLE: 1, NOSCRIPT: 1, TEMPLATE: 1, SVG: 1, IFRAME: 1, FRAME: 1,
              FORM: 1, INPUT: 1, TEXTAREA: 1, SELECT: 1, BUTTON: 1, NAV: 1, FOOTER: 1,
              HEADER: 1, ASIDE: 1, CANVAS: 1, VIDEO: 1, AUDIO: 1, OBJECT: 1, EMBED: 1
            };

            function clean(value, limit) {
              if (typeof value !== 'string') return '';
              var out = value.replace(/\s+/g, ' ').trim();
              if (out.length > limit) out = out.substring(0, limit);
              return out;
            }

            function isSkipped(node, root) {
              var current = node;
              var guard = 0;
              while (current && current !== root && guard < 64) {
                var name = current.nodeName;
                if (name && SKIP[name.toUpperCase()]) return true;
                if (current.nodeType === 1) {
                  if (current.hidden) return true;
                  if (current.getAttribute && current.getAttribute('aria-hidden') === 'true') return true;
                }
                current = current.parentNode;
                guard += 1;
              }
              return false;
            }

            function scoreOf(root) {
              var paragraphs = root.querySelectorAll('p');
              var limit = paragraphs.length < 400 ? paragraphs.length : 400;
              var total = 0;
              for (var i = 0; i < limit; i++) {
                var node = paragraphs[i];
                if (isSkipped(node, root)) continue;
                var text = node.textContent;
                if (text) total += text.length;
              }
              return total;
            }

            var best = null;
            var bestScore = 0;
            var candidates = document.querySelectorAll('article, main, [role="main"]');
            for (var a = 0; a < candidates.length && a < 40; a++) {
              var candidate = candidates[a];
              if (isSkipped(candidate, document)) continue;
              var candidateScore = scoreOf(candidate);
              if (candidateScore > bestScore) {
                bestScore = candidateScore;
                best = candidate;
              }
            }
            if (!best || bestScore < MIN_TEXT_CHARS) {
              var containers = body.querySelectorAll('div, section');
              var scanned = 0;
              for (var b = 0; b < containers.length && scanned < 300; b++) {
                var container = containers[b];
                scanned += 1;
                if (isSkipped(container, document)) continue;
                if (container.querySelectorAll('p').length < 3) continue;
                var containerScore = scoreOf(container);
                if (containerScore > bestScore) {
                  bestScore = containerScore;
                  best = container;
                }
              }
            }
            if (!best || bestScore < MIN_TEXT_CHARS) return null;

            var nodes = best.querySelectorAll(BLOCK_SELECTOR);
            var blocks = [];
            var payloadChars = 0;
            var totalChars = 0;
            var skipInside = null;
            var visited = 0;
            for (var n = 0; n < nodes.length && visited < MAX_SCAN_NODES; n++) {
              visited += 1;
              if (blocks.length >= MAX_BLOCKS) break;
              if (payloadChars >= MAX_BLOCK_BUDGET_CHARS) break;
              var node = nodes[n];
              if (skipInside && skipInside.contains(node)) continue;
              if (isSkipped(node, best)) continue;
              var tag = node.nodeName.toUpperCase();
              var type = null;
              if (tag === 'H2') { type = 'h2'; }
              else if (tag === 'H3') { type = 'h3'; }
              else if (tag === 'P') { type = 'p'; }
              else if (tag === 'LI') { type = 'li'; }
              else if (tag === 'BLOCKQUOTE') { type = 'quote'; }
              if (!type) continue;
              if ((tag === 'H2' || tag === 'H3' || tag === 'P') && node.querySelector(BLOCK_SELECTOR)) continue;
              var text = clean(node.textContent, MAX_BLOCK_CHARS);
              if (!text) continue;
              if (tag === 'LI' || tag === 'BLOCKQUOTE') skipInside = node;
              // Hitung biaya JSON nyata (sudah termasuk escape \" dan \\) agar budget
              // tidak pernah terlampaui oleh teks padat tanda kutip / backslash.
              var blockCost = JSON.stringify(text).length + 24;
              if (payloadChars + blockCost > MAX_BLOCK_BUDGET_CHARS) break;
              blocks.push({ t: type, c: text });
              payloadChars += blockCost;
              totalChars += text.length;
            }
            if (blocks.length === 0 || totalChars < MIN_TEXT_CHARS) return null;

            var title = clean(document.title, 240);
            if (!title) {
              var heading = document.querySelector('h1');
              if (heading) title = clean(heading.textContent, 240);
            }
            var byline = '';
            var authorMeta = document.querySelector('meta[name="author"]');
            if (authorMeta) byline = clean(authorMeta.getAttribute('content'), 120);
            if (!byline) {
              var authorNode = document.querySelector('[rel="author"], [itemprop="author"], .byline');
              if (authorNode && !isSkipped(authorNode, document)) {
                byline = clean(authorNode.textContent, 120);
              }
            }
            var siteName = '';
            var siteMeta = document.querySelector('meta[property="og:site_name"]');
            if (siteMeta) siteName = clean(siteMeta.getAttribute('content'), 100);
            if (!siteName) siteName = clean(location.hostname, 100);

            var payload = JSON.stringify({
              title: title,
              byline: byline,
              siteName: siteName,
              blocks: blocks
            });
            if (payload.length > MAX_PAYLOAD_CHARS) return null;
            return payload;
          } catch (e) {
            return null;
          }
        })()
    """.trimIndent()
}