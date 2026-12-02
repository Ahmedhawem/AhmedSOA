(function () {
  'use strict';
  const marker = location.pathname.indexOf('/stitch/');
  const contextPath = marker >= 0 ? location.pathname.slice(0, marker) : '';
  document.documentElement.classList.add('pawcare-data-pending');
  const tableBody = document.querySelector('#patientTable tbody');
  const drawer = document.getElementById('patientDrawer');
  const search = document.getElementById('searchInput');
  const filters = document.getElementById('speciesFilterGroup');
  if (!tableBody || !drawer) return;
  let patients = [];
  let speciesFilter = 'all';

  function el(tag, className, text) {
    const item = document.createElement(tag);
    if (className) item.className = className;
    if (text != null) item.textContent = text;
    return item;
  }
  function formatAge(dateText) {
    if (!dateText) return 'Age unavailable';
    const birth = new Date(dateText + 'T00:00:00');
    const now = new Date();
    let months = (now.getFullYear() - birth.getFullYear()) * 12 + now.getMonth() - birth.getMonth();
    if (now.getDate() < birth.getDate()) months--;
    return months < 12 ? Math.max(0, months) + ' months' : Math.floor(months / 12) + ' years';
  }
  function matches(patient) {
    const query = (search ? search.value : '').trim().toLowerCase();
    const species = String(patient.speciesCode || '').toLowerCase();
    return (!query || (patient.name + ' ' + species + ' ' + (patient.breedCode || '')).toLowerCase().includes(query))
      && (speciesFilter === 'all' || species.includes(speciesFilter));
  }
  function renderRows() {
    tableBody.replaceChildren();
    const visible = patients.filter(matches);
    if (!visible.length) {
      const row = el('tr'); const cell = el('td', 'p-6 text-on-surface-variant', patients.length ? 'No patients match this filter.' : 'No animals are currently linked to your recorded care.');
      cell.colSpan = 6; row.appendChild(cell); tableBody.appendChild(row); return;
    }
    visible.forEach(function (patient) {
      const row = el('tr', 'patient-row hover:bg-surface-container-low transition-colors');
      const first = el('td', 'py-3.5 px-6');
      const name = el('strong', 'font-label-lg text-label-lg text-on-surface', patient.name);
      first.append(name, el('span', 'block font-label-sm text-label-sm text-on-surface-variant', [patient.speciesCode, patient.breedCode].filter(Boolean).join(' • ')));
      const privacy = el('td', 'py-3.5 px-4 text-on-surface-variant', 'Owner details protected');
      const ageSex = el('td', 'py-3.5 px-4 text-on-surface-variant', formatAge(patient.birthDate) + ' • ' + patient.sex);
      const state = el('td', 'py-3.5 px-4 text-on-surface-variant', patient.active ? 'Active' : 'Inactive');
      const visit = el('td', 'py-3.5 px-4 text-on-surface-variant', 'Care relationship verified');
      const action = el('td', 'py-3.5 px-6 text-right');
      const button = el('button', 'rounded-full bg-primary-container text-on-primary-container px-3 py-2 font-label-sm text-label-sm', 'Open care record');
      button.type = 'button'; button.addEventListener('click', function () { showPatient(patient); }); action.appendChild(button);
      row.append(first, privacy, ageSex, state, visit, action); tableBody.appendChild(row);
    });
  }
  async function api(path) {
    const response = await window.PawCareAuth.request(path, { headers: { Accept: 'application/json' } });
    const payload = await response.json().catch(function () { return {}; });
    if (!response.ok) {
      const error = new Error(payload.message || payload.detail || 'The care record could not be loaded.');
      error.status = response.status;
      throw error;
    }
    return payload;
  }
  function medicalRecordForm(patient, existing) {
    const heading = el(existing ? 'h3' : 'h2', existing ? 'font-headline-sm text-headline-sm text-on-surface' : 'font-title-lg text-title-lg text-on-surface',
      existing ? 'Update medical record' : patient.name);
    const description = el('p', 'font-body-sm text-on-surface-variant', existing
      ? 'Save changes to the medical summary.' : 'Create the initial medical summary for this animal.');
    if (existing) drawer.append(heading, description);
    else drawer.replaceChildren(heading, description);
    const form = el('form', 'flex flex-col gap-space-sm');
    form.innerHTML = '<label class="font-label-sm text-label-sm text-on-surface">Allergies<textarea name="allergies" rows="2" class="block w-full mt-1 bg-surface-container-low p-3 rounded-xl"></textarea></label>' +
      '<label class="font-label-sm text-label-sm text-on-surface">Chronic conditions<textarea name="chronicConditions" rows="2" class="block w-full mt-1 bg-surface-container-low p-3 rounded-xl"></textarea></label>' +
      '<label class="font-label-sm text-label-sm text-on-surface">Blood group<input name="bloodGroup" maxlength="10" class="block w-full mt-1 bg-surface-container-low p-3 rounded-xl"></label>' +
      '<p class="font-body-sm text-on-surface-variant" role="status"></p><button type="submit" class="self-start rounded-full bg-primary-container text-on-primary-container px-4 py-2 font-label-md text-label-md">' +
      (existing ? 'Save medical record' : 'Create medical record') + '</button>';
    form.elements.allergies.value = existing && existing.allergies || '';
    form.elements.chronicConditions.value = existing && existing.chronicConditions || '';
    form.elements.bloodGroup.value = existing && existing.bloodGroup || '';
    form.addEventListener('submit', async function (event) {
      event.preventDefault();
      const button = form.querySelector('button'); const feedback = form.querySelector('[role="status"]');
      button.disabled = true; feedback.textContent = 'Saving medical record…';
      try {
        const response = await window.PawCareAuth.request('/api/animals/' + encodeURIComponent(patient.id) + '/medical-record', {
          method: existing ? 'PUT' : 'POST', headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
          body: JSON.stringify({ allergies: form.elements.allergies.value.trim() || null,
            chronicConditions: form.elements.chronicConditions.value.trim() || null,
            bloodGroup: form.elements.bloodGroup.value.trim() || null })
        });
        const result = await response.json().catch(function () { return {}; });
        if (!response.ok) throw new Error(result.message || result.detail || 'Medical record was not saved.');
        await showPatient(patient);
      } catch (error) { button.disabled = false; feedback.textContent = error.message; feedback.className = 'font-body-sm text-error'; feedback.setAttribute('role', 'alert'); }
    });
    drawer.appendChild(form);
  }
  function medicalEntryForms(patient, record) {
    const vaccine = el('form', 'mt-space-sm flex flex-col gap-space-xs rounded-xl bg-surface-container-low p-space-sm');
    vaccine.innerHTML = '<h3 class="font-label-lg text-label-lg text-on-surface">Record a vaccination</h3>' +
      '<p class="font-body-sm text-on-surface-variant">The server validates the code against its vaccine catalog.</p>' +
      '<input name="vaccineCode" required maxlength="40" placeholder="Vaccine code" class="bg-surface-container-lowest p-2 rounded-lg">' +
      '<input name="vaccineName" required maxlength="120" placeholder="Vaccine name" class="bg-surface-container-lowest p-2 rounded-lg">' +
      '<input name="administeredDate" type="date" required class="bg-surface-container-lowest p-2 rounded-lg">' +
      '<input name="nextDueDate" type="date" class="bg-surface-container-lowest p-2 rounded-lg">' +
      '<input name="batchNumber" maxlength="80" placeholder="Batch number (optional)" class="bg-surface-container-lowest p-2 rounded-lg">' +
      '<p class="font-body-sm text-on-surface-variant" role="status"></p><button type="submit" class="self-start rounded-full bg-primary-container text-on-primary-container px-4 py-2 font-label-sm text-label-sm">Save vaccination</button>';
    const treatment = el('form', 'mt-space-sm flex flex-col gap-space-xs rounded-xl bg-surface-container-low p-space-sm');
    treatment.innerHTML = '<h3 class="font-label-lg text-label-lg text-on-surface">Record a treatment</h3>' +
      '<p class="font-body-sm text-on-surface-variant">Include an accepted appointment ID to complete that appointment together with the treatment record.</p>' +
      '<input name="appointmentId" type="number" min="1" step="1" placeholder="Appointment ID (optional)" class="bg-surface-container-lowest p-2 rounded-lg">' +
      '<input name="diagnosis" required maxlength="255" placeholder="Diagnosis" class="bg-surface-container-lowest p-2 rounded-lg">' +
      '<input name="medication" required maxlength="255" placeholder="Medication" class="bg-surface-container-lowest p-2 rounded-lg">' +
      '<input name="dosage" maxlength="120" placeholder="Dosage (optional)" class="bg-surface-container-lowest p-2 rounded-lg">' +
      '<textarea name="clinicalNotes" rows="2" placeholder="Clinical notes (optional)" class="bg-surface-container-lowest p-2 rounded-lg"></textarea>' +
      '<p class="font-body-sm text-on-surface-variant" role="status"></p><button type="submit" class="self-start rounded-full bg-primary-container text-on-primary-container px-4 py-2 font-label-sm text-label-sm">Save treatment</button>';
    vaccine.elements.administeredDate.value = new Date().toISOString().slice(0, 10);
    vaccine.addEventListener('submit', function (event) {
      event.preventDefault();
      const data = Object.fromEntries(new FormData(vaccine).entries());
      saveMedicalEntry(vaccine, '/vaccinations', { vaccineCode: data.vaccineCode.trim(), vaccineName: data.vaccineName.trim(),
        administeredDate: data.administeredDate, nextDueDate: data.nextDueDate || null, batchNumber: data.batchNumber.trim() || null }, patient);
    });
    treatment.addEventListener('submit', function (event) {
      event.preventDefault();
      const data = Object.fromEntries(new FormData(treatment).entries());
      saveMedicalEntry(treatment, '/treatments', { appointmentId: data.appointmentId ? Number(data.appointmentId) : null,
        diagnosis: data.diagnosis.trim(), medication: data.medication.trim(), dosage: data.dosage.trim() || null,
        clinicalNotes: data.clinicalNotes.trim() || null }, patient);
    });
    drawer.append(vaccine, treatment);
  }
  async function saveMedicalEntry(form, path, payload, patient) {
    const button = form.querySelector('button'); const feedback = form.querySelector('[role="status"]');
    button.disabled = true; feedback.textContent = 'Saving…';
    try {
      const response = await window.PawCareAuth.request('/api/animals/' + encodeURIComponent(patient.id) + path, {
        method: 'POST', headers: { 'Content-Type': 'application/json', Accept: 'application/json' }, body: JSON.stringify(payload)
      });
      const result = await response.json().catch(function () { return {}; });
      if (!response.ok) throw new Error(result.message || result.detail || 'The medical entry was not saved.');
      await showPatient(patient);
    } catch (error) { button.disabled = false; feedback.textContent = error.message; feedback.className = 'font-body-sm text-error'; feedback.setAttribute('role', 'alert'); }
  }
  async function showPatient(patient) {
    drawer.replaceChildren(el('h2', 'font-title-lg text-title-lg text-on-surface', patient.name),
      el('p', 'font-body-sm text-on-surface-variant', [patient.speciesCode, patient.breedCode, patient.sex, patient.weightKg == null ? null : patient.weightKg + ' kg'].filter(Boolean).join(' • ')),
      el('p', 'font-body-sm text-on-surface-variant', 'Loading authorized medical history…'));
    try {
      let record;
      try { record = await api('/api/animals/' + encodeURIComponent(patient.id) + '/medical-record'); }
      catch (error) { if (error.status === 404) { medicalRecordForm(patient, null); return; } throw error; }
      const [vaccinations, treatments] = await Promise.all([
        api('/api/animals/' + encodeURIComponent(patient.id) + '/vaccinations'),
        api('/api/animals/' + encodeURIComponent(patient.id) + '/treatments')
      ]);
      drawer.replaceChildren(el('h2', 'font-title-lg text-title-lg text-on-surface', patient.name),
        el('p', 'font-body-sm text-on-surface-variant', [patient.speciesCode, patient.breedCode, patient.sex, patient.weightKg == null ? null : patient.weightKg + ' kg'].filter(Boolean).join(' • ')),
        el('h3', 'font-headline-sm text-headline-sm text-on-surface', 'Medical record'),
        el('p', 'font-body-sm text-on-surface-variant', 'Allergies: ' + (record.allergies || 'Not recorded')),
        el('p', 'font-body-sm text-on-surface-variant', 'Chronic conditions: ' + (record.chronicConditions || 'Not recorded')),
        el('p', 'font-body-sm text-on-surface-variant', 'Blood group: ' + (record.bloodGroup || 'Not recorded')),
        el('h3', 'font-headline-sm text-headline-sm text-on-surface', 'Vaccinations (' + vaccinations.length + ')'),
        el('p', 'font-body-sm text-on-surface-variant', vaccinations.length ? vaccinations.map(function (v) { return v.vaccineName + ' — ' + v.administeredDate; }).join(' · ') : 'No vaccinations recorded.'),
        el('h3', 'font-headline-sm text-headline-sm text-on-surface', 'Treatments (' + treatments.length + ')'),
        el('p', 'font-body-sm text-on-surface-variant', treatments.length ? treatments.map(function (t) { return t.diagnosis + ' — ' + t.treatmentDate; }).join(' · ') : 'No treatments recorded.'));
      medicalRecordForm(patient, record);
      medicalEntryForms(patient, record);
    } catch (error) {
      drawer.replaceChildren(el('h2', 'font-title-lg text-title-lg text-on-surface', patient.name),
        el('p', 'font-body-sm text-error', error.message || 'Could not load the authorized record.'));
    }
  }
  if (search) search.addEventListener('input', renderRows);
  if (filters) filters.addEventListener('click', function (event) {
    const button = event.target.closest('[data-species]'); if (!button) return;
    speciesFilter = button.dataset.species === 'all' ? 'all' : button.dataset.species;
    renderRows();
  });
  fetch(contextPath + '/api/veterinarians/me/patients', { headers: { Accept: 'application/json', Authorization: 'Bearer ' + window.PawCareAuth.getToken() } })
    .then(async function (response) {
      const data = await response.json().catch(function () { return {}; });
      if (!response.ok) throw new Error(data.message || 'Authorized patients could not be loaded.');
      patients = data; renderRows();
      document.documentElement.classList.remove('pawcare-data-pending');
    }).catch(function (error) {
      tableBody.replaceChildren(); const row = el('tr'); const cell = el('td', 'p-6 text-error', error.message || 'Patient directory unavailable.'); cell.colSpan = 6; row.appendChild(cell); tableBody.appendChild(row);
      drawer.replaceChildren(el('p', 'text-on-surface-variant', 'No patient details are shown until authorized patient data is available.'));
      document.documentElement.classList.remove('pawcare-data-pending');
    });
})();
