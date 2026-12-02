(function () {
  'use strict';
  const marker = window.location.pathname.indexOf('/stitch/');
  const contextPath = marker < 0 ? '' : window.location.pathname.slice(0, marker);
  document.querySelectorAll('button[onclick*="triggerNotification"]').forEach(function (button) { button.hidden = true; });
  const clinicHeading = Array.from(document.querySelectorAll('h2')).find(function (node) {
    return node.textContent.trim() === 'Applications Awaiting Credentialing';
  });
  let clinicWorkspace = clinicHeading;
  while (clinicWorkspace && !clinicWorkspace.classList.contains('xl:grid-cols-12')) clinicWorkspace = clinicWorkspace.parentElement;
  if (clinicWorkspace) {
    clinicWorkspace.innerHTML = '<section class="xl:col-span-12 bg-surface-container-lowest rounded-2xl shadow-sm p-6 flex flex-col gap-3">' +
      '<h2 class="font-title-lg text-title-lg text-on-surface font-bold">Clinic partner workflow</h2>' +
      '<p class="font-body-md text-on-surface-variant">Clinic applications, facility credentials and inspection status are not represented in the current Phase 1 database schema, so no clinic approval is recorded here.</p>' +
      '<a class="self-start rounded-full bg-primary-container text-on-primary-container px-5 py-3 font-label-md text-label-md" href="' + contextPath + '/stitch/pawcare_admin_user_management_role_assignment/">Manage veterinarian accounts and profiles</a></section>';
  }

  const veterinarianHeading = Array.from(document.querySelectorAll('h3')).find(function (node) {
    return node.textContent.trim() === 'Individual Veterinarian Licensing Queue';
  });
  let veterinarianPanel = veterinarianHeading;
  while (veterinarianPanel && !veterinarianPanel.classList.contains('lg:col-span-7')) veterinarianPanel = veterinarianPanel.parentElement;
  if (veterinarianPanel) {
    veterinarianPanel.innerHTML = '<h3 class="font-title-lg text-title-lg text-on-surface font-bold">Veterinarian account review</h3>' +
      '<p class="font-body-sm text-on-surface-variant">The schema has account activation and appointment availability, but no separate approval or rejection status. New Admin-created accounts start inactive and unavailable.</p>' +
      '<a class="inline-flex self-start rounded-full bg-primary-container text-on-primary-container px-5 py-3 font-label-md text-label-md" href="' + contextPath + '/stitch/pawcare_admin_user_management_role_assignment/">Open veterinarian management</a>';
  }

  const metricsGrid = Array.from(document.querySelectorAll('main div.grid')).find(function (element) {
    return element.classList.contains('lg:grid-cols-6');
  });
  function renderMetric(label, value, description) {
    const card = document.createElement('article');
    card.className = 'bg-surface-container-lowest p-4 rounded-2xl shadow-sm flex flex-col justify-between gap-2';
    const number = document.createElement('div'); number.className = 'font-display-lg-mobile text-display-lg-mobile text-on-surface font-bold'; number.textContent = String(value);
    const name = document.createElement('div'); name.className = 'font-label-md text-label-md text-on-surface-variant'; name.textContent = label;
    const note = document.createElement('p'); note.className = 'font-label-sm text-on-surface-variant'; note.textContent = description;
    card.append(number, name, note); return card;
  }
  async function loadMetrics() {
    if (!metricsGrid) return;
    metricsGrid.replaceChildren(renderMetric('Live Admin Metrics', '…', 'Loading database-backed counts…'));
    try {
      const values = await Promise.all([
        get('/api/admin/users'), get('/api/admin/veterinarians'),
        get('/api/admin/moderation/pending/adoptions'), get('/api/admin/moderation/pending/lost-found')
      ]);
      const users = values[0], profiles = values[1], adoptionQueue = values[2], lostFoundQueue = values[3];
      const activeVetIds = new Set(users.filter(function (user) { return user.role === 'VETERINARIAN' && user.active; })
        .map(function (user) { return Number(user.id); }));
      const eligible = profiles.filter(function (profile) { return profile.available && activeVetIds.has(Number(profile.userId)); }).length;
      metricsGrid.replaceChildren(
        renderMetric('User accounts', users.length, users.filter(function (user) { return user.active; }).length + ' active'),
        renderMetric('Veterinarian profiles', profiles.length, eligible + ' active and available for appointments'),
        renderMetric('Pending adoption listings', adoptionQueue.length, 'Awaiting moderation'),
        renderMetric('Pending Lost & Found reports', lostFoundQueue.length, 'Awaiting moderation')
      );
    } catch (error) {
      metricsGrid.replaceChildren(renderMetric('Admin metrics unavailable', '—', error.message || 'Could not load current counts.'));
    }
  }
  const heading = Array.from(document.querySelectorAll('h3')).find(function (node) { return node.textContent.trim() === 'Community Content Moderation'; });
  if (!heading) return;
  let panel = heading;
  while (panel && !panel.classList.contains('lg:col-span-5')) panel = panel.parentElement;
  if (!panel) return;
  const esc = function (value) {
    return String(value == null ? '' : value).replace(/[&<>"']/g, function (c) {
      return ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c];
    });
  };
  panel.innerHTML = '<div class="flex items-center justify-between gap-3"><div><h3 class="font-title-lg text-title-lg text-on-surface font-bold">Community Content Moderation</h3><p class="font-body-sm text-on-surface-variant">Pending adoption listings and Lost &amp; Found reports</p></div><button type="button" data-reload-moderation class="rounded-full bg-surface-container-high px-3 py-2 font-label-sm">Refresh</button></div><div id="adminModerationQueue" class="space-y-space-sm"><p class="font-body-sm text-on-surface-variant" role="status">Loading moderation queues…</p></div>';
  const queue = panel.querySelector('#adminModerationQueue');
  function itemHtml(kind, item) {
    const adoption = kind === 'adoption';
    const id = item.id;
    const title = adoption ? (item.title || item.animalName || 'Adoption listing') : ((item.reportType || 'Report') + ' • ' + (item.animalName || 'Unidentified animal'));
    const detail = [adoption ? item.speciesCode : item.speciesCode, adoption ? item.breedCode : item.breedCode, adoption ? item.city : item.location, item.description].filter(Boolean).join(' • ');
    const imageUrl = contextPath + (adoption ? '/api/adoptions/' + encodeURIComponent(id) + '/photo' : '/api/lost-found/' + encodeURIComponent(id) + '/photo');
    return '<article class="rounded-xl bg-surface-container-low p-space-sm space-y-space-sm"><div class="flex gap-space-sm"><img class="w-16 h-16 rounded-xl object-cover bg-surface-container" src="' + imageUrl + '" alt="Photo for ' + esc(title) + '"><div class="min-w-0"><h4 class="font-label-lg text-label-lg font-bold text-on-surface">' + esc(title) + '</h4><p class="font-body-sm text-on-surface-variant break-words">' + esc(detail) + '</p><p class="font-label-sm text-on-surface-variant">' + (adoption ? 'Adoption listing' : 'Lost & Found report') + ' #' + esc(id) + '</p></div></div><div class="flex justify-end gap-2"><button type="button" data-decision="REJECTED" data-kind="' + kind + '" data-id="' + esc(id) + '" class="rounded-full bg-secondary-container px-4 py-2 font-label-sm font-semibold">Reject</button><button type="button" data-decision="APPROVED" data-kind="' + kind + '" data-id="' + esc(id) + '" class="rounded-full bg-primary px-4 py-2 text-on-primary font-label-sm font-semibold">Approve</button></div></article>';
  }
  async function get(path) {
    const response = await window.PawCareAuth.request(path, { headers: { Accept: 'application/json' } });
    const body = await response.json().catch(function () { return {}; });
    if (!response.ok) throw new Error(body.message || body.detail || 'Could not load the moderation queue.');
    return body;
  }
  async function load() {
    queue.innerHTML = '<p class="font-body-sm text-on-surface-variant" role="status">Loading moderation queues…</p>';
    try {
      const lists = await Promise.all([get('/api/admin/moderation/pending/adoptions'), get('/api/admin/moderation/pending/lost-found')]);
      const cards = lists[0].map(function (item) { return itemHtml('adoption', item); }).concat(lists[1].map(function (item) { return itemHtml('lost-found', item); }));
      queue.innerHTML = cards.length ? cards.join('') : '<p class="font-body-md text-on-surface-variant" role="status">No reports or listings are waiting for moderation.</p>';
    } catch (error) {
      queue.innerHTML = '<p class="font-body-sm text-error" role="alert">' + esc(error.message) + '</p><button type="button" data-reload-moderation class="rounded-full bg-surface-container-high px-3 py-2">Try again</button>';
    }
  }
  loadMetrics();
  panel.addEventListener('click', async function (event) {
    if (event.target.closest('[data-reload-moderation]')) { load(); return; }
    const button = event.target.closest('[data-decision]');
    if (!button) return;
    const decision = button.dataset.decision;
    const reason = decision === 'REJECTED' ? window.prompt('Reason for rejecting this item:') : '';
    if (decision === 'REJECTED' && (reason == null || !reason.trim())) return;
    button.disabled = true;
    const url = button.dataset.kind === 'adoption'
      ? '/api/admin/adoptions/' + encodeURIComponent(button.dataset.id) + '/moderation'
      : '/api/admin/lost-found/' + encodeURIComponent(button.dataset.id) + '/moderation';
    try {
      const response = await window.PawCareAuth.request(url, {
        method: 'PATCH', headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
        body: JSON.stringify({ decision: decision, reason: reason || null })
      });
      if (!response.ok) {
        const errorBody = await response.json().catch(function () { return {}; });
        throw new Error(errorBody.message || errorBody.detail || 'The moderation decision was not saved.');
      }
      await load();
    } catch (error) {
      button.disabled = false;
      queue.prepend(Object.assign(document.createElement('p'), { className: 'text-error font-body-sm', textContent: error.message }));
    }
  });
  document.addEventListener('DOMContentLoaded', load, { once: true });
})();
