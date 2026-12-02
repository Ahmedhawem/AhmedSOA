(function () {
  'use strict';
  const marker = location.pathname.indexOf('/stitch/');
  const contextPath = marker >= 0 ? location.pathname.slice(0, marker) : '';
  const section = document.getElementById('adopt');
  if (!section) return;
  const escapeHtml = function (value) {
    return String(value == null ? '' : value).replace(/[&<>"']/g, function (c) {
      return ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c];
    });
  };
  const node = function (tag, className, text) {
    const element = document.createElement(tag);
    if (className) element.className = className;
    if (text != null) element.textContent = text;
    return element;
  };
  section.replaceChildren(
    node('h2', 'font-headline-md text-headline-md text-on-surface', 'Pets looking for a home'),
    node('p', 'font-body-md text-body-md text-on-surface-variant', 'Browse approved adoption listings. The details and status below come from PawCare.'),
    node('p', 'font-body-sm text-on-surface-variant', 'Loading available pets…')
  );
  const publicMessage = section.querySelector('p:last-child');
  const list = node('div', 'grid grid-cols-1 md:grid-cols-2 gap-space-md');
  let listings = [];

  async function loadListings() {
    publicMessage.textContent = 'Loading available pets…';
    try {
      const response = await fetch(contextPath + '/api/adoptions', { headers: { Accept: 'application/json' } });
      if (!response.ok) throw new Error('Adoption listings could not be loaded. Please try again.');
      listings = await response.json();
      list.replaceChildren();
      if (!listings.length) {
        publicMessage.textContent = 'There are no approved listings available right now.';
      } else {
        publicMessage.textContent = '';
        listings.forEach(function (listing) {
          const card = node('article', 'bg-surface-container-lowest rounded-lg p-space-md shadow-sm flex flex-col gap-space-sm');
          const image = node('img', 'w-full h-48 rounded-DEFAULT object-cover bg-surface-container');
          image.alt = 'Photo of ' + (listing.animalName || 'animal available for adoption');
          image.src = contextPath + '/api/adoptions/' + encodeURIComponent(listing.id) + '/photo';
          image.addEventListener('error', function () { image.hidden = true; }, { once: true });
          const title = node('h3', 'font-headline-sm text-headline-sm text-on-surface', listing.animalName || listing.title);
          const summary = node('p', 'font-body-sm text-body-sm text-on-surface-variant',
            [listing.speciesCode, listing.breedCode, listing.sex, listing.city].filter(Boolean).join(' • '));
          const details = node('p', 'font-body-sm text-body-sm text-on-surface-variant', listing.description || '');
          details.hidden = true;
          const actions = node('div', 'flex flex-wrap gap-2');
          const detailButton = node('button', 'rounded-full bg-surface-container-high px-4 py-2 font-label-md text-label-md', 'View details');
          detailButton.type = 'button';
          detailButton.addEventListener('click', function () {
            details.hidden = !details.hidden;
            detailButton.textContent = details.hidden ? 'View details' : 'Hide details';
          });
          const hasSession = window.PawCareAuth && window.PawCareAuth.getToken();
          const apply = node('a', 'rounded-full bg-primary-container text-on-primary-container px-4 py-2 font-label-md text-label-md',
            hasSession ? 'Request adoption' : 'Sign in to request');
          apply.href = hasSession
            ? contextPath + '/stitch/adoption_application_barnaby/?listingId=' + encodeURIComponent(listing.id)
            : contextPath + '/stitch/pawcare_sign_in/';
          actions.append(detailButton, apply);
          card.append(image, title, summary, details, actions);
          list.appendChild(card);
        });
      }
      section.appendChild(list);
      loadOwnerPanel();
    } catch (error) {
      publicMessage.textContent = error.message || 'Adoption listings could not be loaded.';
      publicMessage.setAttribute('role', 'alert');
      const retry = node('button', 'rounded-full bg-surface-container-high px-4 py-2 font-label-md text-label-md', 'Try again');
      retry.type = 'button'; retry.addEventListener('click', loadListings); section.appendChild(retry);
    }
  }

  async function loadOwnerPanel() {
    if (!window.PawCareAuth || !window.PawCareAuth.getToken()) return;
    const token = window.PawCareAuth.getToken();
    try {
      const response = await fetch(contextPath + '/api/auth/me', { headers: { Authorization: 'Bearer ' + token, Accept: 'application/json' } });
      if (!response.ok) return;
      const user = await response.json();
      if (user.role !== 'OWNER') return;
      renderOwnerPanel();
    } catch (_) { /* Public browsing remains available if an optional session check fails. */ }
  }

  async function ownerRequest(path, options) {
    const response = await window.PawCareAuth.request(path, Object.assign({ headers: { Accept: 'application/json' } }, options || {}));
    const body = await response.json().catch(function () { return {}; });
    if (!response.ok) throw new Error(body.message || body.detail || 'The adoption action failed.');
    return body;
  }

  async function renderOwnerPanel() {
    const panel = node('section', 'mt-space-lg flex flex-col gap-space-md');
    panel.innerHTML = '<h2 class="font-headline-md text-headline-md text-on-surface">Your adoption activity</h2>' +
      '<form id="adoption-listing-form" class="bg-surface-container-lowest rounded-lg p-space-md shadow-sm grid grid-cols-1 gap-space-sm">' +
      '<h3 class="font-headline-sm text-headline-sm text-on-surface">Create a listing for one of your animals</h3>' +
      '<label class="font-label-md text-label-md">Animal<select name="animalId" required class="block w-full mt-1 bg-surface-container-low p-3 rounded-xl"></select></label>' +
      '<label class="font-label-md text-label-md">Listing title<input name="title" required maxlength="140" class="block w-full mt-1 bg-surface-container-low p-3 rounded-xl"></label>' +
      '<label class="font-label-md text-label-md">City<input name="city" required maxlength="100" class="block w-full mt-1 bg-surface-container-low p-3 rounded-xl"></label>' +
      '<label class="font-label-md text-label-md">Description<textarea name="description" required rows="3" class="block w-full mt-1 bg-surface-container-low p-3 rounded-xl"></textarea></label>' +
      '<label class="font-label-md text-label-md">Photo (JPEG or PNG)<input name="photo" type="file" accept="image/jpeg,image/png" required class="block w-full mt-1"></label>' +
      '<p id="adoption-listing-feedback" class="font-body-sm text-on-surface-variant" role="status"></p>' +
      '<button class="rounded-full bg-primary-container text-on-primary-container px-5 py-3 font-label-md text-label-md" type="submit">Submit listing for review</button></form>' +
      '<div><h3 class="font-headline-sm text-headline-sm text-on-surface">Your listings and received requests</h3><div id="owner-listings" class="flex flex-col gap-space-sm"><p class="font-body-sm text-on-surface-variant">Loading your listings…</p></div></div>' +
      '<div><h3 class="font-headline-sm text-headline-sm text-on-surface">Requests you submitted</h3><div id="owner-requests" class="flex flex-col gap-space-sm"><p class="font-body-sm text-on-surface-variant">Loading your requests…</p></div></div>';
    section.appendChild(panel);
    const form = panel.querySelector('#adoption-listing-form');
    const animalSelect = form.elements.animalId;
    try {
      const response = await window.PawCareAuth.request('/api/animals', { headers: { Accept: 'application/json' } });
      if (!response.ok) throw new Error('Your animals could not be loaded.');
      const animals = await response.json();
      animalSelect.replaceChildren(new Option(animals.length ? 'Select an active animal' : 'No animals registered', ''));
      animals.filter(function (animal) { return animal.active; }).forEach(function (animal) {
        animalSelect.add(new Option(animal.name, animal.id));
      });
      form.addEventListener('submit', submitListing);
      await loadOwnerListings();
      await loadOwnerRequests();
    } catch (error) {
      form.querySelector('#adoption-listing-feedback').textContent = error.message;
      form.querySelector('button[type="submit"]').disabled = true;
    }
  }

  async function submitListing(event) {
    event.preventDefault();
    const form = event.currentTarget;
    const file = form.elements.photo.files[0];
    const feedback = form.querySelector('#adoption-listing-feedback');
    if (!file || !['image/jpeg', 'image/png'].includes(file.type)) {
      feedback.textContent = 'Choose a JPEG or PNG photo.'; feedback.setAttribute('role', 'alert'); return;
    }
    const data = new FormData();
    ['animalId', 'title', 'city', 'description'].forEach(function (key) { data.append(key, form.elements[key].value.trim()); });
    data.append('photo', file);
    const button = form.querySelector('button[type="submit"]'); button.disabled = true;
    feedback.textContent = 'Submitting listing…';
    try {
      await ownerRequest('/api/adoptions', { method: 'POST', body: data });
      feedback.textContent = 'Listing submitted. It will appear publicly after approval.';
      form.reset(); await loadOwnerListings();
    } catch (error) { feedback.textContent = error.message; feedback.setAttribute('role', 'alert'); }
    finally { button.disabled = false; }
  }

  async function loadOwnerListings() {
    const target = section.querySelector('#owner-listings');
    const rows = await ownerRequest('/api/adoptions/mine');
    target.replaceChildren();
    if (!rows.length) { target.appendChild(node('p', 'font-body-sm text-on-surface-variant', 'You have no adoption listings.')); return; }
    for (const listing of rows) {
      const card = node('article', 'bg-surface-container-lowest rounded-lg p-space-md shadow-sm flex flex-col gap-space-xs');
      card.append(node('strong', 'font-label-lg text-label-lg text-on-surface', (listing.animalName || listing.title) + ' — ' + listing.adoptionStatus + ' / ' + listing.moderationStatus));
      if (listing.moderationReason) card.appendChild(node('p', 'font-body-sm text-on-surface-variant', listing.moderationReason));
      if (listing.adoptionStatus === 'AVAILABLE') {
        const close = node('button', 'self-start rounded-full bg-surface-container-high px-4 py-2 font-label-md text-label-md', 'Close listing'); close.type = 'button';
        close.addEventListener('click', async function () {
          close.disabled = true;
          try { await ownerRequest('/api/adoptions/' + encodeURIComponent(listing.id) + '/status', { method: 'PATCH', headers: { 'Content-Type': 'application/json', Accept: 'application/json' }, body: JSON.stringify({ status: 'CANCELLED' }) }); await loadOwnerListings(); }
          catch (error) { close.disabled = false; card.appendChild(node('p', 'text-error font-body-sm', error.message)); }
        }); card.appendChild(close);
        try {
          const requests = await ownerRequest('/api/adoptions/' + encodeURIComponent(listing.id) + '/requests');
          requests.forEach(function (request) {
            const item = node('div', 'border-t border-outline-variant/30 pt-2 flex flex-col gap-1');
            item.append(node('span', 'font-label-sm text-label-sm text-on-surface-variant', 'Request ' + request.id + ': ' + request.status), node('p', 'font-body-sm text-on-surface', request.motivationMessage));
            if (request.status === 'PENDING') ['ACCEPTED', 'REJECTED'].forEach(function (decision) {
              const action = node('button', 'self-start mr-2 rounded-full bg-primary-container text-on-primary-container px-3 py-1 font-label-sm text-label-sm', decision === 'ACCEPTED' ? 'Accept request' : 'Reject request'); action.type = 'button';
              action.addEventListener('click', async function () {
                action.disabled = true;
                try { await ownerRequest('/api/adoption-requests/' + encodeURIComponent(request.id) + '/decision', { method: 'PATCH', headers: { 'Content-Type': 'application/json', Accept: 'application/json' }, body: JSON.stringify({ decision: decision }) }); await loadOwnerListings(); }
                catch (error) { action.disabled = false; item.appendChild(node('p', 'text-error font-body-sm', error.message)); }
              }); item.appendChild(action);
            });
            card.appendChild(item);
          });
        } catch (error) { card.appendChild(node('p', 'text-error font-body-sm', error.message)); }
      }
      target.appendChild(card);
    }
  }

  async function loadOwnerRequests() {
    const target = section.querySelector('#owner-requests');
    try {
      const requests = await ownerRequest('/api/adoptions/requests/mine'); target.replaceChildren();
      if (!requests.length) { target.appendChild(node('p', 'font-body-sm text-on-surface-variant', 'You have not submitted any adoption requests.')); return; }
      requests.forEach(function (request) {
        const item = node('article', 'bg-surface-container-lowest rounded-lg p-space-md shadow-sm');
        item.append(node('strong', 'font-label-md text-label-md text-on-surface', 'Listing #' + request.listingId + ' — ' + request.status), node('p', 'font-body-sm text-on-surface-variant', request.motivationMessage));
        if (request.status === 'PENDING') {
          const cancel = node('button', 'mt-2 rounded-full bg-surface-container-high px-4 py-2 font-label-sm text-label-sm', 'Cancel request'); cancel.type = 'button';
          cancel.addEventListener('click', async function () { cancel.disabled = true; try { await ownerRequest('/api/adoption-requests/' + encodeURIComponent(request.id) + '/cancel', { method: 'PATCH' }); await loadOwnerRequests(); } catch (error) { cancel.disabled = false; item.appendChild(node('p', 'text-error font-body-sm', error.message)); } }); item.appendChild(cancel);
        }
        target.appendChild(item);
      });
    } catch (error) { target.replaceChildren(node('p', 'text-error font-body-sm', error.message)); }
  }

  loadListings();
})();
