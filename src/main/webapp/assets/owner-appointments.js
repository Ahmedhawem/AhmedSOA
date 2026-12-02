(function () {
  'use strict';

  const endpoint = '/ws/appointments';
  const soapNamespace = 'http://soap.pawcare.com/';
  const envelopeNamespace = 'http://schemas.xmlsoap.org/soap/envelope/';
  const panel = document.getElementById('ownerAppointments');
  if (!panel) return;

  function escapeHtml(value) {
    return String(value == null ? '' : value).replace(/[&<>"']/g, function (character) {
      return ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[character];
    });
  }

  function contextPath() {
    const marker = window.location.pathname.indexOf('/stitch/');
    return marker >= 0 ? window.location.pathname.slice(0, marker) : '';
  }

  function soapBody(operation, fields) {
    const body = fields.map(function (field) {
      return '<paw:' + field.name + '>' + escapeHtml(field.value) + '</paw:' + field.name + '>';
    }).join('');
    return '<?xml version="1.0" encoding="UTF-8"?>' +
      '<soap:Envelope xmlns:soap="' + envelopeNamespace + '" xmlns:paw="' + soapNamespace + '">' +
      '<soap:Body><paw:' + operation + '>' + body + '</paw:' + operation + '></soap:Body></soap:Envelope>';
  }

  function localName(element) { return element.localName || element.nodeName.split(':').pop(); }

  async function callSoap(operation, fields) {
    const response = await window.PawCareAuth.request(endpoint, {
      method: 'POST',
      headers: { 'Content-Type': 'text/xml; charset=utf-8', Accept: 'text/xml' },
      body: soapBody(operation, fields || [])
    });
    const source = await response.text();
    const xml = new DOMParser().parseFromString(source, 'application/xml');
    if (!response.ok || xml.getElementsByTagNameNS(envelopeNamespace, 'Fault').length) {
      const fault = xml.getElementsByTagName('faultstring')[0];
      throw new Error(fault ? fault.textContent : 'Appointment request failed.');
    }
    if (xml.getElementsByTagName('parsererror').length) throw new Error('The appointment service returned an unreadable response.');
    return xml;
  }

  function text(parent, name) {
    for (const child of Array.from(parent.getElementsByTagName('*'))) {
      if (localName(child) === name) return child.textContent || '';
    }
    return '';
  }

  function formatDate(value) {
    const date = new Date(value);
    return Number.isNaN(date.getTime()) ? value : new Intl.DateTimeFormat(undefined, {
      dateStyle: 'medium', timeStyle: 'short'
    }).format(date);
  }

  function statusClass(status) {
    if (status === 'ACCEPTED' || status === 'COMPLETED') return 'bg-primary-fixed text-on-primary-fixed-variant';
    if (status === 'REJECTED' || status === 'CANCELLED') return 'bg-error-container text-on-error-container';
    return 'bg-tertiary-fixed text-on-tertiary-fixed-variant';
  }

  function render(appointments, animals) {
    if (!appointments.length) {
      panel.innerHTML = '<p class="text-on-surface-variant font-body-md">No appointments yet.</p>';
      return;
    }
    panel.innerHTML = appointments.map(function (appointment) {
      const animal = animals.get(appointment.animalId);
      const canCancel = appointment.status === 'PENDING' || appointment.status === 'ACCEPTED';
      return '<article class="rounded-DEFAULT bg-surface-container-low p-space-sm space-y-space-xs" data-appointment-id="' +
        escapeHtml(appointment.id) + '"><div class="flex items-start justify-between gap-space-sm"><div class="min-w-0">' +
        '<h3 class="font-label-lg text-label-lg font-bold text-on-surface">' + escapeHtml(animal ? animal.name : 'Animal #' + appointment.animalId) + '</h3>' +
        '<p class="font-body-sm text-body-sm text-on-surface-variant">' + escapeHtml(formatDate(appointment.scheduledAt)) + '</p></div>' +
        '<span class="rounded-full px-2.5 py-1 font-label-sm text-label-sm font-bold ' + statusClass(appointment.status) + '">' + escapeHtml(appointment.status) + '</span></div>' +
        '<p class="font-body-sm text-body-sm text-on-surface-variant">' + escapeHtml(appointment.reason) + '</p>' +
        (appointment.rejectionReason ? '<p class="font-body-sm text-body-sm text-error">' + escapeHtml(appointment.rejectionReason) + '</p>' : '') +
        (canCancel ? '<button type="button" data-cancel-appointment="' + escapeHtml(appointment.id) + '" class="rounded-full bg-surface-container-high px-4 py-2 font-label-md text-label-md font-semibold text-on-surface">Cancel appointment</button>' : '') +
        '</article>';
    }).join('');
  }

  async function load() {
    panel.innerHTML = '<p class="text-on-surface-variant font-body-md" role="status">Loading appointments…</p>';
    try {
      const results = await Promise.all([
        callSoap('getOwnerAppointments').then(function (xml) {
          return Array.from(xml.getElementsByTagName('*')).filter(function (element) {
            const names = Array.from(element.children).map(localName);
            return names.includes('id') && names.includes('animalId') && names.includes('scheduledAt') && names.includes('status');
          }).map(function (element) {
            return {
              id: text(element, 'id'), animalId: Number(text(element, 'animalId')),
              scheduledAt: text(element, 'scheduledAt'), reason: text(element, 'reason'),
              status: text(element, 'status'), rejectionReason: text(element, 'rejectionReason')
            };
          });
        }),
        window.PawCareAuth.request('/api/animals', { headers: { Accept: 'application/json' } }).then(async function (response) {
          if (!response.ok) throw new Error('Could not load your animals.');
          const rows = await response.json();
          return new Map(rows.map(function (animal) { return [Number(animal.id), animal]; }));
        })
      ]);
      render(results[0], results[1]);
    } catch (error) {
      panel.innerHTML = '<p class="text-error font-body-md" role="alert">' + escapeHtml(error.message || 'Could not load appointments.') + '</p>' +
        '<button type="button" data-reload-appointments class="rounded-full bg-surface-container-high px-4 py-2 font-label-md text-label-md font-semibold">Try again</button>';
    }
  }

  panel.addEventListener('click', async function (event) {
    const cancel = event.target.closest('[data-cancel-appointment]');
    if (cancel) {
      if (!window.confirm('Cancel this appointment?')) return;
      cancel.disabled = true;
      try {
        const xml = await callSoap('cancelAppointment', [{ name: 'appointmentId', value: cancel.dataset.cancelAppointment }]);
        const result = Array.from(xml.getElementsByTagName('*')).find(function (element) { return localName(element) === 'cancelled'; });
        if (!result || result.textContent.trim() !== 'true') throw new Error('The appointment was not cancelled.');
        await load();
      } catch (error) {
        cancel.disabled = false;
        const notice = document.createElement('p');
        notice.className = 'text-error font-body-sm';
        notice.setAttribute('role', 'alert');
        notice.textContent = error.message || 'The appointment could not be cancelled.';
        cancel.insertAdjacentElement('afterend', notice);
      }
      return;
    }
    if (event.target.closest('[data-reload-appointments]')) load();
  });

  document.addEventListener('DOMContentLoaded', load, { once: true });
})();
