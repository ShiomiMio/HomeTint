// "My uploads" on the community's web pages (Web.kt): a library zip chosen in a file field is sent as the request's
// body (with the session's form token), with progress: sending, then the server's checks. The page reloads when it is
// in; a refusal is said in the server's words. Also the page's menus (one open at a time; a click elsewhere or Escape
// closes it) and dialogs.
(() => {
  'use strict';

  // ---- menus and dialogs ----------------------------------------------------------------------------------------
  const menus = Array.from(document.querySelectorAll('details.menu-anchor'));
  menus.forEach((m) => m.addEventListener('toggle', () => {
    if (m.open) menus.forEach((o) => { if (o !== m) o.open = false; });
  }));
  document.addEventListener('click', (e) => menus.forEach((m) => { if (m.open && !m.contains(e.target)) m.open = false; }));
  document.addEventListener('keydown', (e) => {
    if (e.key !== 'Escape') return;
    menus.forEach((m) => {
      if (!m.open) return;
      m.open = false;
      m.querySelector('summary').focus();
    });
  });
  document.querySelectorAll('[data-dialog]').forEach((b) => b.addEventListener('click', () => {
    const d = document.getElementById(b.dataset.dialog);
    const menu = b.closest('details');
    if (menu) menu.open = false;
    if (!d || typeof d.showModal !== 'function') return;
    d.showModal();
    // (Closed again: focus goes back to what opened it, or the menu's button when that was a menu item.)
    d.addEventListener('close', () => (menu ? menu.querySelector('summary') : b).focus(), { once: true });
  }));
  document.querySelectorAll('dialog [data-close]').forEach((b) => b.addEventListener('click', () => b.closest('dialog').close()));

  // ---- pictures turned away -----------------------------------------------------------------------------------------
  // A page of many icons can ask for more of them at once than the server answers one visitor (503), and a browser
  // doesn't ask again for a picture that failed: asked for again after a second, then after four, each a little apart
  // from the others; then left (one taken down never comes).
  const asked = new WeakMap();
  function askAgain(img) {
    const src = img.getAttribute('src') || '';
    const n = asked.get(img) || 0;
    if (n >= 2 || !src.includes('/files/')) return;
    asked.set(img, n + 1);
    setTimeout(() => img.setAttribute('src', src), (n ? 4000 : 1000) + Math.random() * 500);
  }
  document.addEventListener('error', (e) => { if (e.target instanceof HTMLImageElement) askAgain(e.target); }, true);
  // (Those that failed before this script ran.)
  document.querySelectorAll('img').forEach((img) => { if (img.complete && !img.naturalWidth) askAgain(img); });

  // ---- a review or an answer as typed: its counter (characters of the most), and past its lines a message the form
  // won't be sent without (as the app's dialog says it).
  document.querySelectorAll('textarea[data-count]').forEach((t) => {
    const out = document.getElementById(t.dataset.count);
    const max = Number(t.dataset.lines) || 0;
    const update = () => {
      if (out) out.textContent = out.dataset.format.replace('%1$d', String(t.value.length)).replace('%2$d', out.dataset.max);
      const over = max > 0 && t.value.split('\n').length > max;
      t.setCustomValidity(over ? t.dataset.linesError : '');
      if (out) out.classList.toggle('over', over);
    };
    t.addEventListener('input', update);
    update();
  });

  // ---- a list with new reviews or answers in it: read once shown (their "new" labels stay until the page is opened
  // again). The page's own form, sent in the background.
  document.querySelectorAll('form[data-seen]').forEach((f) => {
    fetch(f.action, { method: 'POST', body: new URLSearchParams(new FormData(f)), credentials: 'same-origin', redirect: 'manual' }).catch(() => { /* next time */ });
  });

  // ---- a page's statement (shiomi.moe's nav.js): character by character, word by word in Latin script, each fading in
  // and coming into focus 22 ms apart; only when motion is welcome. Until split it waits hidden (web.css shows it after
  // 1.2 s anyway).
  const still = !window.matchMedia || window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  document.querySelectorAll('.page-top .statement').forEach((st) => {
    if (!still) {
      let i = 0;
      const walker = document.createTreeWalker(st, NodeFilter.SHOW_TEXT);
      const nodes = [];
      for (let n = walker.nextNode(); n; n = walker.nextNode()) nodes.push(n);
      const piece = /\u2060?[\u3000-\u9fff\uf900-\ufaff\uff00-\uffef]\u2060?|[^\s\u3000-\u9fff\uf900-\ufaff\uff00-\uffef]+\s*|\s+/g;
      nodes.forEach((node) => {
        const frag = document.createDocumentFragment();
        (node.data.match(piece) || []).forEach((part) => {
          if (/^\s+$/.test(part)) { frag.appendChild(document.createTextNode(part)); return; }
          const span = document.createElement('span');
          span.className = 'st-ch';
          span.textContent = part;
          span.style.setProperty('--i', String(i++));
          frag.appendChild(span);
        });
        node.replaceWith(frag);
      });
    }
    st.classList.add('st-split');
  });

  // ---- snackbars and sharing --------------------------------------------------------------------------------------
  // (One live region, there from the start, so screen readers announce what is put in it.)
  const live = document.createElement('div');
  live.className = 'vh';
  live.setAttribute('role', 'status');
  document.body.appendChild(live);
  /** Says [text] in a snackbar for a few seconds (as the server's own, web.css: gone after its animation). */
  function snackbar(text) {
    document.querySelectorAll('.snackbar').forEach((s) => s.remove());
    const s = document.createElement('div');
    s.className = 'snackbar';
    s.setAttribute('aria-hidden', 'true');
    s.textContent = text;
    document.body.appendChild(s);
    live.textContent = text;
    s.addEventListener('animationend', () => s.remove());
  }
  // A page's share button: the system's share sheet where there is one, else its address copied.
  document.querySelectorAll('[data-share]').forEach((b) => {
    if (!navigator.share && !(navigator.clipboard && window.isSecureContext)) return;
    b.hidden = false;
    b.addEventListener('click', () => {
      const url = b.dataset.share;
      if (navigator.share) {
        navigator.share({ title: document.title, url }).catch(() => { /* closed */ });
      } else {
        navigator.clipboard.writeText(url).then(() => snackbar(b.dataset.copied), () => { /* refused */ });
      }
    });
  });

  // A snackbar the server put in the page (after a change): said by the live region too, as one from this script is.
  const told = document.querySelector('.snackbar[role="status"]');
  if (told) setTimeout(() => { live.textContent = told.textContent; }, 300);

  // ---- one's picture (the account page) -------------------------------------------------------------------------
  // The picture chosen is cropped to its middle square and drawn at most 512 px (64 at least), then sent as a PNG with
  // the form token in a header; the server keeps it and shows it at once, so the page reloads. A refusal is said.
  const avatar = document.querySelector('[data-avatar-upload]');
  if (avatar) {
    const input = avatar.querySelector('input[type="file"]');
    const said = avatar.querySelector('.status');
    const LIMIT = 1024 * 1024;
    const png = (canvas) => new Promise((ok, fail) => canvas.toBlob((b) => (b ? ok(b) : fail(new Error('png'))), 'image/png'));
    input.addEventListener('change', async () => {
      const file = input.files && input.files[0];
      input.value = '';
      if (!file) return;
      said.textContent = avatar.dataset.sending;
      // (A file the browser can't read as a picture is the picture's fault, not the server's.)
      let picture;
      try {
        picture = await createImageBitmap(file);
      } catch (e) {
        said.textContent = avatar.dataset.badImage;
        return;
      }
      try {
        const side = Math.min(picture.width, picture.height);
        const x = (picture.width - side) / 2;
        const y = (picture.height - side) / 2;
        let body = null;
        // (A busy photo can make a large PNG: smaller sizes until it fits the server's 1 MB.)
        for (const size of [512, 384, 256, 128, 64]) {
          const out = Math.max(64, Math.min(size, side));
          const canvas = document.createElement('canvas');
          canvas.width = out;
          canvas.height = out;
          const g = canvas.getContext('2d');
          g.imageSmoothingQuality = 'high';
          g.drawImage(picture, x, y, side, side, 0, 0, out, out);
          body = await png(canvas);
          if (body.size <= LIMIT) break;
        }
        if (picture.close) picture.close();
        const r = await fetch('web/avatar', {
          method: 'POST', credentials: 'same-origin', body,
          headers: { 'Content-Type': 'image/png', 'X-Form-Token': avatar.dataset.token },
        });
        if (r.ok) {
          location.reload();
          return;
        }
        let message = avatar.dataset.error;
        try { message = (await r.json()).message || message; } catch (e) { /* the default */ }
        said.textContent = message;
      } catch (e) {
        said.textContent = avatar.dataset.error;
      }
    });
  }

  // ---- the admins' charts -----------------------------------------------------------------------------------------
  // Each column of a chart says its date and values in a title (read without the script); with it, a tooltip shows
  // them instead: under the pointer, or with the arrow keys once the chart has focus (Home and End: the first and last).
  // The other columns dim. The daily table under the charts holds the same values for screen readers.
  document.querySelectorAll('.chart .plot').forEach((plot) => {
    const cols = Array.from(plot.querySelectorAll('.col'));
    if (!cols.length) return;
    const names = Array.from(plot.closest('.chart').querySelectorAll('.legend li')).map((li) => li.textContent);
    cols.forEach((c) => c.removeAttribute('title'));
    const rtl = getComputedStyle(plot).direction === 'rtl';
    let tip = null;
    let at = -1;
    function show(i) {
      if (at >= 0) cols[at].classList.remove('on');
      at = i;
      const c = cols[i];
      c.classList.add('on');
      if (!tip) {
        tip = document.createElement('div');
        tip.className = 'tip';
        tip.setAttribute('aria-hidden', 'true');
        plot.appendChild(tip);
      }
      // (The date, then the values; with several series each value leads its series' name, keyed by a short stroke.)
      tip.textContent = '';
      const many = names.length > 1;
      tip.classList.toggle('many', many);
      const date = document.createElement('div');
      date.className = 'tip-date';
      date.textContent = c.dataset.d || '';
      tip.appendChild(date);
      (c.dataset.v || '').split('|').forEach((v, k) => {
        const row = document.createElement('div');
        row.className = 'tip-row';
        const b = document.createElement('b');
        b.textContent = v;
        if (many) {
          const key = document.createElement('span');
          key.className = 'tip-key s' + (k + 1);
          const name = document.createElement('span');
          name.className = 'tip-name';
          name.textContent = names[k] || '';
          row.append(key, b, name);
        } else {
          row.appendChild(b);
        }
        tip.appendChild(row);
      });
      // (Centred over the column and kept inside the chart; above its bars. Shown first: a hidden tooltip measures 0.)
      tip.hidden = false;
      const p = plot.getBoundingClientRect();
      const r = c.getBoundingClientRect();
      const top = Array.from(c.children).reduce((m, b) => Math.min(m, b.getBoundingClientRect().top), r.bottom);
      const x = Math.max(0, Math.min(p.width - tip.offsetWidth, r.left - p.left + r.width / 2 - tip.offsetWidth / 2));
      tip.style.left = x + 'px';
      tip.style.top = (top - p.top - tip.offsetHeight - 8) + 'px';
    }
    function hide() {
      if (at >= 0) cols[at].classList.remove('on');
      at = -1;
      if (tip) tip.hidden = true;
    }
    plot.addEventListener('pointermove', (e) => {
      const c = e.target.closest('.col');
      if (c && cols.indexOf(c) !== at) show(cols.indexOf(c));
    });
    plot.addEventListener('pointerdown', (e) => {
      const c = e.target.closest('.col');
      if (c) show(cols.indexOf(c));
    });
    plot.addEventListener('pointerleave', (e) => { if (e.pointerType === 'mouse' && document.activeElement !== plot) hide(); });
    plot.tabIndex = 0;
    plot.addEventListener('focus', () => show(at >= 0 ? at : cols.length - 1));
    plot.addEventListener('blur', hide);
    plot.addEventListener('keydown', (e) => {
      const step = { ArrowLeft: rtl ? 1 : -1, ArrowRight: rtl ? -1 : 1 }[e.key];
      let i = at;
      if (step) i = Math.max(0, Math.min(cols.length - 1, (at < 0 ? cols.length - 1 : at) + step));
      else if (e.key === 'Home') i = 0;
      else if (e.key === 'End') i = cols.length - 1;
      else if (e.key === 'Escape') return hide();
      else return;
      e.preventDefault();
      show(i);
    });
  });
  // (A tap outside a chart puts its tooltip away.)
  document.addEventListener('pointerdown', (e) => {
    if (e.target.closest('.chart .plot')) return;
    document.querySelectorAll('.chart .tip').forEach((t) => { t.hidden = true; });
    document.querySelectorAll('.chart .col.on').forEach((c) => c.classList.remove('on'));
  });

  // ---- uploading --------------------------------------------------------------------------------------------------
  const section = document.getElementById('upload');
  if (!section) return;
  const token = section.dataset.token;
  const bar = section.querySelector('.progress');
  const status = section.querySelector('.status');
  const privateBox = section.querySelector('input[name="private"]');

  /** Shows how far the upload is (0 to 1), or that the server is checking it (null: no measure of that). */
  function progress(p) {
    bar.hidden = false;
    if (p === null) {
      bar.classList.add('indeterminate');
      bar.removeAttribute('aria-valuenow');
    } else {
      bar.classList.remove('indeterminate');
      bar.style.setProperty('--p', String(p));
      bar.setAttribute('aria-valuenow', String(Math.round(p * 100)));
    }
  }

  function send(file, replace) {
    if (!file) return;
    // (Too large: said at once, without sending it.)
    const max = Number(section.dataset.max);
    if (max > 0 && file.size > max) {
      bar.hidden = true;
      status.textContent = section.dataset.large;
      return;
    }
    // (The form token in a header, not the address: addresses end up in logs. A new version keeps who sees the
    // library, so only a new upload says "private".)
    const query = new URLSearchParams();
    if (replace) query.set('replace', replace);
    else if (privateBox && privateBox.checked) query.set('private', '1');
    const xhr = new XMLHttpRequest();
    xhr.open('POST', 'web/upload' + (query.toString() ? '?' + query.toString() : ''));
    xhr.setRequestHeader('Content-Type', 'application/zip');
    xhr.setRequestHeader('X-Form-Token', token);
    progress(0);
    status.textContent = section.dataset.sending;
    xhr.upload.onprogress = (e) => {
      if (!e.lengthComputable) return;
      progress(e.loaded / e.total);
      // (Every byte handed over: the server checks it now.)
      if (e.loaded >= e.total) {
        progress(null);
        status.textContent = section.dataset.checking;
      }
    };
    xhr.onload = () => {
      if (xhr.status >= 200 && xhr.status < 300) {
        // (My uploads again, naming what came in.)
        let id = '';
        try { id = JSON.parse(xhr.responseText).library.id || ''; } catch (e) { /* none */ }
        location.replace(id ? 'me?uploaded=' + encodeURIComponent(id) : 'me');
        return;
      }
      bar.hidden = true;
      // (A proxy in front refuses a body over its own limit without saying anything.)
      let message = xhr.status === 413 ? section.dataset.large : section.dataset.error;
      try { message = JSON.parse(xhr.responseText).message || message; } catch (e) { /* the default */ }
      status.textContent = message;
    };
    xhr.onerror = () => {
      bar.hidden = true;
      status.textContent = section.dataset.error;
    };
    xhr.send(file);
  }

  // A library zip dropped anywhere on the page goes up as a new library (the list shows where while one is dragged).
  let depth = 0;
  const carriesFile = (e) => e.dataTransfer && Array.from(e.dataTransfer.types || []).includes('Files');
  document.addEventListener('dragenter', (e) => {
    if (!carriesFile(e)) return;
    depth++;
    section.classList.add('dropping');
  });
  document.addEventListener('dragleave', (e) => {
    if (!carriesFile(e)) return;
    depth = Math.max(0, depth - 1);
    if (depth === 0) section.classList.remove('dropping');
  });
  document.addEventListener('dragover', (e) => {
    if (!carriesFile(e)) return;
    e.preventDefault();
    e.dataTransfer.dropEffect = 'copy';
  });
  document.addEventListener('drop', (e) => {
    if (!carriesFile(e)) return;
    e.preventDefault();
    depth = 0;
    section.classList.remove('dropping');
    const file = Array.from(e.dataTransfer.files).find((f) => /\.zip$/i.test(f.name) || f.type === 'application/zip');
    if (file) send(file, null);
  });

  document.querySelectorAll('input[type="file"]').forEach((input) => {
    input.addEventListener('change', () => {
      const menu = input.closest('details');
      if (menu) menu.open = false;
      send(input.files && input.files[0], input.dataset.replace || null);
      input.value = '';
    });
  });
})();
