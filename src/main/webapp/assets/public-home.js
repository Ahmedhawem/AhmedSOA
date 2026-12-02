(() => {
  'use strict';
  const parts = location.pathname.split('/').filter(Boolean);
  const context = parts.length ? `/${parts[0]}` : '';
  const listingsPage = `${context}/stitch/pawcare_public_landing_page/#adopt`;
  const menu = document.querySelector('.menu-toggle');
  const nav = document.querySelector('#primary-nav');
  if (menu && nav) {
    menu.addEventListener('click', () => {
      const open = menu.getAttribute('aria-expanded') !== 'true';
      menu.setAttribute('aria-expanded', String(open));
      menu.setAttribute('aria-label', open ? 'Close navigation' : 'Open navigation');
      nav.classList.toggle('open', open);
    });
    nav.addEventListener('click', event => {
      if (event.target.closest('a')) {
        nav.classList.remove('open');
        menu.setAttribute('aria-expanded', 'false');
        menu.setAttribute('aria-label', 'Open navigation');
      }
    });
  }
  const year = document.querySelector('#copyright-year');
  if (year) year.textContent = String(new Date().getFullYear());

  const ageLabel = months => {
    if (!Number.isInteger(months) || months < 0) return '';
    if (months < 12) return `${months} ${months === 1 ? 'month' : 'months'}`;
    const years = Math.floor(months / 12), remainder = months % 12;
    return remainder ? `${years} yr ${remainder} mo` : `${years} ${years === 1 ? 'year' : 'years'}`;
  };
  const showState = (container, message, error = false) => {
    const state = document.createElement('p');
    state.className = `listing-state${error ? ' error' : ''}`;
    state.textContent = message;
    container.replaceChildren(state);
    container.setAttribute('aria-busy', 'false');
  };
  function makeCard(item) {
    const card = document.createElement('article'); card.className = 'listing-card';
    const picture = document.createElement('div'); picture.className = 'listing-photo-wrap';
    const fallback = document.createElement('div'); fallback.className = 'listing-no-photo';
    fallback.setAttribute('aria-label', 'Pet photo unavailable'); fallback.textContent = '♥'; picture.append(fallback);
    if (item.id != null) {
      const image = document.createElement('img'); image.className = 'listing-photo'; image.loading = 'lazy';
      image.alt = item.animalName ? `Photo of ${item.animalName}` : 'Pet available for adoption';
      image.src = `${context}/api/adoptions/${encodeURIComponent(item.id)}/photo`;
      image.addEventListener('load', () => fallback.remove(), { once: true });
      image.addEventListener('error', () => image.remove(), { once: true }); picture.prepend(image);
    }
    const badge = document.createElement('span'); badge.className = 'available-tag'; badge.textContent = 'Available'; picture.append(badge);
    const content = document.createElement('div'); content.className = 'listing-content';
    const row = document.createElement('div'); row.className = 'listing-title-row';
    const name = document.createElement('h3'); name.textContent = item.animalName || item.title || 'A PawCare friend'; row.append(name);
    const ageText = ageLabel(item.ageMonths);
    if (ageText) { const age = document.createElement('span'); age.className = 'listing-age'; age.textContent = ageText; row.append(age); }
    content.append(row);
    const breedText = [item.breedCode, item.speciesCode].filter(value => typeof value === 'string' && value.trim()).join(' · ');
    if (breedText) { const breed = document.createElement('p'); breed.className = 'listing-breed'; breed.textContent = breedText; content.append(breed); }
    if (typeof item.city === 'string' && item.city.trim()) { const city = document.createElement('p'); city.className = 'listing-city'; city.textContent = item.city; content.append(city); }
    card.append(picture, content); return card;
  }
  async function loadListings() {
    const container = document.querySelector('#featured-listings'); if (!container) return;
    try {
      const response = await fetch(`${context}/api/adoptions`, { headers: { Accept: 'application/json' } });
      if (!response.ok) throw new Error(`Request failed: ${response.status}`);
      const data = await response.json(); if (!Array.isArray(data)) throw new Error('Unexpected response');
      const available = data.filter(item => item && String(item.status).toUpperCase() === 'AVAILABLE');
      if (!available.length) { showState(container, 'No adoption listings are available right now. Please check back soon.'); return; }
      container.replaceChildren(...available.slice(0, 3).map(makeCard)); container.setAttribute('aria-busy', 'false');
    } catch (_) {
      showState(container, 'Adoption listings are temporarily unavailable. Please try again shortly.', true);
      const link = document.createElement('a'); link.className = 'text-link'; link.href = listingsPage;
      link.textContent = 'Open adoption listings →'; container.append(link);
    }
  }
  loadListings();
})();
