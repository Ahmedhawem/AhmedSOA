(function () {
  'use strict';
  const table = document.getElementById('directory-table-body');
  if (!table) return;
  const status = document.createElement('p');
  status.className = 'px-space-md py-space-sm font-body-sm text-on-surface-variant';
  status.setAttribute('role', 'status');
  table.closest('.overflow-x-auto')?.insertAdjacentElement('beforebegin', status);

  // The current API supports account activation only; it has no role-assignment, invite,
  // export, clinic affiliation, or last-active operations.
  ['#inspector-overlay', '#role-confirm-modal', '#role-gov-modal', '#btn-export-csv'].forEach(function (selector) {
    const element = document.querySelector(selector);
    if (element) element.hidden = true;
  });
  document.getElementById('adminUnsupportedMetrics')?.remove();
  const clinicFilter = document.getElementById('filter-clinic');
  if (clinicFilter) clinicFilter.closest('div')?.remove();
  document.querySelectorAll('.role-governance, [data-role-assignment]').forEach(function (element) { element.hidden = true; });

  const invite = document.getElementById('btn-invite-user');
  if (invite) {
    invite.hidden = false;
    invite.textContent = 'Add veterinarian';
  }
  const veterinarianPanel = document.createElement('section');
  veterinarianPanel.className = 'mx-space-md mb-space-md rounded-DEFAULT bg-surface-container-lowest p-space-md shadow-sm flex flex-col gap-space-sm';
  veterinarianPanel.innerHTML = '<h2 class="font-headline-sm text-headline-sm text-on-surface">Veterinarian accounts and profiles</h2>' +
    '<p class="font-body-sm text-on-surface-variant">New accounts start inactive and unavailable. Activate the account from User Management, then enable appointment availability here.</p>' +
    '<div id="veterinarian-profile-list" class="flex flex-col gap-space-xs"><p class="font-body-sm text-on-surface-variant">Loading veterinarian profiles…</p></div>' +
    '<form id="create-veterinarian-form" class="hidden grid grid-cols-1 md:grid-cols-2 gap-space-sm border-t border-outline-variant/30 pt-space-sm">' +
    '<h3 class="md:col-span-2 font-label-lg text-label-lg text-on-surface">Create veterinarian account</h3>' +
    '<input name="firstName" required maxlength="80" placeholder="First name" class="bg-surface-container-low p-3 rounded-xl">' +
    '<input name="lastName" required maxlength="80" placeholder="Last name" class="bg-surface-container-low p-3 rounded-xl">' +
    '<input name="email" type="email" required maxlength="150" placeholder="Email" class="bg-surface-container-low p-3 rounded-xl">' +
    '<input name="password" type="password" required autocomplete="new-password" placeholder="Initial password" class="bg-surface-container-low p-3 rounded-xl">' +
    '<input name="phone" maxlength="30" placeholder="Phone (optional)" class="bg-surface-container-low p-3 rounded-xl">' +
    '<input name="licenseNumber" required maxlength="60" placeholder="License number" class="bg-surface-container-low p-3 rounded-xl">' +
    '<input name="specialty" required maxlength="120" placeholder="Specialty" class="bg-surface-container-low p-3 rounded-xl">' +
    '<input name="clinicAddress" maxlength="255" placeholder="Clinic address (optional)" class="bg-surface-container-low p-3 rounded-xl">' +
    '<p id="create-vet-feedback" class="md:col-span-2 font-body-sm text-on-surface-variant" role="status"></p>' +
    '<button type="submit" class="md:col-span-2 justify-self-start rounded-full bg-primary-container text-on-primary-container px-5 py-3 font-label-md text-label-md">Create inactive veterinarian account</button></form>';
  status.insertAdjacentElement('afterend', veterinarianPanel);

  const esc = function (value) {
    return String(value == null ? '' : value).replace(/[&<>"']/g, function (c) {
      return ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c];
    });
  };
  let users = [];
  let veterinarianProfiles = [];
  function render() {
    const query = (document.getElementById('user-search-input')?.value || '').trim().toLowerCase();
    const roleFilter = document.getElementById('filter-role')?.value || 'ALL';
    const statusFilter = document.getElementById('filter-status')?.value || 'ALL';
    const rows = users.filter(function (user) {
      const text = [user.firstName, user.lastName, user.email, user.role, user.id].join(' ').toLowerCase();
      return text.includes(query) && (roleFilter === 'ALL' || user.role === roleFilter) &&
        (statusFilter === 'ALL' || (user.active ? 'ACTIVE' : 'INACTIVE') === statusFilter);
    });
    status.textContent = 'Showing ' + rows.length + ' account record(s). Clinic affiliation and last activity are not available from the current API.';
    table.innerHTML = rows.map(function (user) {
      const fullName = [user.firstName, user.lastName].filter(Boolean).join(' ');
      const registered = user.createdAt ? new Date(user.createdAt).toLocaleDateString() : '—';
      const action = '<button type="button" data-toggle-active="' + esc(user.id) + '" data-next-active="' + (!user.active) + '" class="rounded-full px-3 py-1.5 font-label-sm text-label-sm font-semibold ' + (user.active ? 'bg-secondary-container text-on-secondary' : 'bg-primary-container text-on-primary') + '"' + (window.PawCareAuth?.currentUser?.id === user.id && user.active ? ' disabled title="You cannot deactivate your own account."' : '') + '>' + (user.active ? 'Deactivate' : 'Activate') + '</button>';
      return '<tr class="hover:bg-surface transition-colors"><td class="py-3.5 px-space-md"><p class="font-label-lg text-label-lg font-semibold text-on-surface">' + esc(fullName || 'User') + '</p><p class="font-body-sm text-on-surface-variant">ID: ' + esc(user.id) + '</p></td>' +
        '<td class="py-3.5 px-space-md"><p class="font-body-md text-on-surface">' + esc(user.email) + '</p><p class="font-body-sm text-on-surface-variant">Account record</p></td>' +
        '<td class="py-3.5 px-space-md">' + esc(user.role) + '</td><td class="py-3.5 px-space-md">' + (user.active ? 'ACTIVE' : 'INACTIVE') + '</td>' +
        '<td class="py-3.5 px-space-md">' + esc(registered) + '</td><td class="py-3.5 px-space-md text-on-surface-variant">—</td><td class="py-3.5 px-space-md text-right">' + action + '</td></tr>';
    }).join('');
    if (!rows.length) table.innerHTML = '<tr><td colspan="7" class="py-8 px-space-md text-center text-on-surface-variant">No accounts match these filters.</td></tr>';
  }
  async function load() {
    status.textContent = 'Loading accounts…';
    try {
      const response = await window.PawCareAuth.request('/api/admin/users', { headers: { Accept: 'application/json' } });
      const body = await response.json().catch(function () { return {}; });
      if (!response.ok) throw new Error(body.message || body.detail || 'Could not load accounts.');
      users = body;
      render();
      await loadVeterinarianProfiles();
    } catch (error) {
      table.innerHTML = '<tr><td colspan="7" class="py-8 px-space-md text-center text-error" role="alert">' + esc(error.message) + '</td></tr>';
    }
  }
  async function loadVeterinarianProfiles() {
    const target = veterinarianPanel.querySelector('#veterinarian-profile-list');
    try {
      const response = await window.PawCareAuth.request('/api/admin/veterinarians', { headers: { Accept: 'application/json' } });
      const body = await response.json().catch(function () { return {}; });
      if (!response.ok) throw new Error(body.message || 'Could not load veterinarian profiles.');
      veterinarianProfiles = body;
      target.replaceChildren();
      if (!body.length) target.appendChild(Object.assign(document.createElement('p'), { className: 'font-body-sm text-on-surface-variant', textContent: 'No veterinarian profiles exist yet.' }));
      body.forEach(function (profile) {
        const user = users.find(function (item) { return item.id === profile.userId; });
        const row = document.createElement('div');
        row.className = 'flex flex-col md:flex-row md:items-center md:justify-between gap-2 rounded-xl bg-surface-container-low p-space-sm';
        const details = document.createElement('div');
        details.className = 'font-body-sm text-on-surface';
        details.textContent = (user ? user.firstName + ' ' + user.lastName + ' · ' : '') + profile.specialty + ' · ' + profile.licenseNumber + ' · Account ' + (user && user.active ? 'active' : 'inactive');
        const available = document.createElement('input');
        available.type = 'checkbox'; available.checked = profile.available;
        available.disabled = !user || !user.active;
        available.setAttribute('aria-label', 'Available for appointment requests');
        available.addEventListener('change', async function () {
          available.disabled = true;
          try {
            const update = await window.PawCareAuth.request('/api/admin/veterinarians/' + encodeURIComponent(profile.userId), {
              method: 'PUT', headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
              body: JSON.stringify({ licenseNumber: profile.licenseNumber, specialty: profile.specialty,
                clinicAddress: profile.clinicAddress, available: available.checked })
            });
            const result = await update.json().catch(function () { return {}; });
            if (!update.ok) throw new Error(result.message || 'Availability was not changed.');
            profile.available = result.available;
            details.textContent = (user ? user.firstName + ' ' + user.lastName + ' · ' : '') + profile.specialty + ' · ' + profile.licenseNumber + ' · Account ' + (user && user.active ? 'active' : 'inactive');
          } catch (error) { available.checked = !available.checked; status.textContent = error.message; status.className = 'px-space-md py-space-sm font-body-sm text-error'; }
          finally { available.disabled = !user || !user.active; }
        });
        const label = document.createElement('label'); label.className = 'inline-flex items-center gap-2 font-label-sm text-label-sm text-on-surface'; label.append(available, 'Available for appointments');
        row.append(details, label); target.appendChild(row);
      });
    } catch (error) {
      target.replaceChildren(Object.assign(document.createElement('p'), { className: 'font-body-sm text-error', textContent: error.message }));
    }
  }
  ['user-search-input', 'filter-role', 'filter-status'].forEach(function (id) {
    document.getElementById(id)?.addEventListener('input', render);
    document.getElementById(id)?.addEventListener('change', render);
  });
  table.addEventListener('click', async function (event) {
    const button = event.target.closest('[data-toggle-active]');
    if (!button) return;
    const userId = Number(button.dataset.toggleActive);
    const active = button.dataset.nextActive === 'true';
    if (!window.confirm((active ? 'Activate' : 'Deactivate') + ' this account?')) return;
    button.disabled = true;
    try {
      const response = await window.PawCareAuth.request('/api/admin/users/' + encodeURIComponent(userId) + '/status', {
        method: 'PATCH', headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
        body: JSON.stringify({ active: active })
      });
      const body = await response.json().catch(function () { return {}; });
      if (!response.ok) throw new Error(body.message || body.detail || 'Account status was not changed.');
      users = users.map(function (user) { return user.id === body.id ? body : user; });
      render();
      if (body.role === 'VETERINARIAN') await loadVeterinarianProfiles();
    } catch (error) {
      button.disabled = false;
      status.textContent = error.message;
      status.className = 'px-space-md py-space-sm font-body-sm text-error';
    }
  });
  invite?.addEventListener('click', function () {
    const form = veterinarianPanel.querySelector('#create-veterinarian-form');
    form.classList.toggle('hidden');
    form.scrollIntoView({ behavior: 'smooth', block: 'center' });
  });
  veterinarianPanel.querySelector('#create-veterinarian-form').addEventListener('submit', async function (event) {
    event.preventDefault();
    const form = event.currentTarget;
    const feedback = form.querySelector('#create-vet-feedback');
    const button = form.querySelector('button[type="submit"]'); button.disabled = true; feedback.textContent = 'Creating account…';
    const payload = Object.fromEntries(new FormData(form).entries());
    try {
      const response = await window.PawCareAuth.request('/api/admin/veterinarians', {
        method: 'POST', headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
        body: JSON.stringify(payload)
      });
      const body = await response.json().catch(function () { return {}; });
      if (!response.ok) throw new Error(body.message || body.detail || 'The veterinarian account was not created.');
      feedback.textContent = 'Veterinarian profile created as inactive and unavailable. Review the profile and activate it from User Management when appropriate.';
      feedback.className = 'md:col-span-2 font-body-sm text-primary'; form.reset();
      await load();
    } catch (error) { feedback.textContent = error.message; feedback.className = 'md:col-span-2 font-body-sm text-error'; }
    finally { button.disabled = false; }
  });
  document.addEventListener('DOMContentLoaded', load, { once: true });
})();
