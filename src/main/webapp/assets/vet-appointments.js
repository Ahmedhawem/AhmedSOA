(function () {
  'use strict';
  const root = document.querySelector('.flex.flex-col.gap-4.mt-2');
  if (!root) return;
  const soapNs = 'http://schemas.xmlsoap.org/soap/envelope/';
  const serviceNs = 'http://soap.pawcare.com/';
  const contextPath = (function () {
    const marker = location.pathname.indexOf('/stitch/');
    return marker < 0 ? '' : location.pathname.slice(0, marker);
  })();
  const esc = function (value) {
    return String(value == null ? '' : value).replace(/[&<>"']/g, function (c) {
      return ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c];
    });
  };
  const name = function (element) { return element.localName || element.nodeName.split(':').pop(); };
  function childText(element, field) {
    const child = Array.from(element.children).find(function (node) { return name(node) === field; });
    return child ? child.textContent : '';
  }
  async function invoke(operation, params) {
    const fields = (params || []).map(function (entry) { return '<paw:' + entry[0] + '>' + esc(entry[1]) + '</paw:' + entry[0] + '>'; }).join('');
    const response = await window.PawCareAuth.request('/ws/appointments', {
      method: 'POST', headers: { 'Content-Type': 'text/xml; charset=utf-8', Accept: 'text/xml' },
      body: '<?xml version="1.0"?><soap:Envelope xmlns:soap="' + soapNs + '" xmlns:paw="' + serviceNs + '"><soap:Body><paw:' + operation + '>' + fields + '</paw:' + operation + '></soap:Body></soap:Envelope>'
    });
    const xml = new DOMParser().parseFromString(await response.text(), 'application/xml');
    const fault = xml.getElementsByTagName('faultstring')[0];
    if (!response.ok || xml.getElementsByTagNameNS(soapNs, 'Fault').length) throw new Error(fault ? fault.textContent : 'Appointment action failed.');
    return xml;
  }
  function render(rows) {
    if (!rows.length) {
      root.innerHTML = '<p class="font-body-md text-on-surface-variant" role="status">No appointments are assigned to your account.</p>';
      return;
    }
    root.innerHTML = rows.map(function (row) {
      const actions = row.status === 'PENDING'
        ? '<div class="flex gap-2"><button class="rounded-full bg-primary px-4 py-2 text-on-primary font-label-md" data-vet-action="accept" data-id="' + esc(row.id) + '">Accept</button><button class="rounded-full bg-surface-container-high px-4 py-2 text-on-surface font-label-md" data-vet-action="reject" data-id="' + esc(row.id) + '">Reject</button></div>' : '';
      return '<article class="bg-surface-container-low/70 rounded-DEFAULT p-5 shadow-sm flex flex-col gap-3"><div class="flex flex-wrap items-center justify-between gap-2"><strong class="font-title-lg text-title-lg text-primary">Animal #' + esc(row.animalId) + '</strong><span class="rounded-full bg-primary/10 px-3 py-1 font-label-sm font-semibold">' + esc(row.status) + '</span></div><p class="font-body-md text-on-surface">' + esc(row.reason) + '</p><p class="font-body-sm text-on-surface-variant">' + esc(row.scheduledAt) + '</p>' + (row.rejectionReason ? '<p class="font-body-sm text-error">' + esc(row.rejectionReason) + '</p>' : '') + actions + '</article>';
    }).join('');
  }
  async function load() {
    root.innerHTML = '<p class="font-body-md text-on-surface-variant" role="status">Loading assigned appointments…</p>';
    try {
      const xml = await invoke('getVetAppointments');
      const rows = Array.from(xml.getElementsByTagName('*')).filter(function (element) {
        const fields = Array.from(element.children).map(name);
        return fields.includes('id') && fields.includes('animalId') && fields.includes('scheduledAt') && fields.includes('status');
      }).map(function (element) {
        return { id: childText(element, 'id'), animalId: childText(element, 'animalId'), scheduledAt: childText(element, 'scheduledAt'), reason: childText(element, 'reason'), status: childText(element, 'status'), rejectionReason: childText(element, 'rejectionReason') };
      });
      render(rows);
    } catch (error) {
      root.innerHTML = '<p class="text-error" role="alert">' + esc(error.message) + '</p><button type="button" data-vet-reload class="rounded-full bg-surface-container-high px-4 py-2">Try again</button>';
    }
  }
  root.addEventListener('click', async function (event) {
    const button = event.target.closest('[data-vet-action]');
    if (!button) { if (event.target.closest('[data-vet-reload]')) load(); return; }
    const action = button.dataset.vetAction;
    const rejectionReason = action === 'reject' ? window.prompt('Reason for rejecting this request:') : null;
    if (action === 'reject' && (rejectionReason == null || !rejectionReason.trim())) return;
    button.disabled = true;
    try {
      const operation = action === 'accept' ? 'acceptAppointment' : 'rejectAppointment';
      const fields = [['appointmentId', button.dataset.id]];
      if (rejectionReason != null) fields.push(['rejectionReason', rejectionReason.trim()]);
      const xml = await invoke(operation, fields);
      const resultName = action === 'accept' ? 'accepted' : 'rejected';
      const result = Array.from(xml.getElementsByTagName('*')).find(function (element) { return name(element) === resultName; });
      if (!result || result.textContent.trim() !== 'true') throw new Error('The appointment was not updated.');
      await load();
    } catch (error) {
      button.disabled = false;
      const notice = document.createElement('p');
      notice.className = 'text-error font-body-sm';
      notice.setAttribute('role', 'alert');
      notice.textContent = error.message || 'The appointment could not be updated.';
      root.prepend(notice);
    }
  });

  // This dashboard has no API for lab results, inpatient totals or triage counts.
  const metrics = document.getElementById('vetUnsupportedMetrics');
  if (metrics) metrics.remove();
  document.addEventListener('DOMContentLoaded', load, { once: true });
})();
