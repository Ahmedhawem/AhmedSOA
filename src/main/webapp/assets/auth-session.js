(function () {
  'use strict';

  const TOKEN_KEY = 'pawcare.session.token';
  const rolePages = {
    OWNER: 'owner_overview_command_center/',
    VETERINARIAN: 'pawcare_veterinarian_dashboard_daily_workload/',
    ADMIN: 'pawcare_admin_user_management_role_assignment/'
  };

  const path = window.location.pathname;
  const stitchPosition = path.indexOf('/stitch/');
  const contextPath = stitchPosition >= 0 ? path.slice(0, stitchPosition) : '';
  const loginPath = contextPath + '/stitch/pawcare_sign_in/';

  function tokenIsExpired(token) {
    try {
      const payloadPart = token.split('.')[1];
      const base64 = payloadPart.replace(/-/g, '+').replace(/_/g, '/');
      const payload = JSON.parse(window.atob(base64));
      return typeof payload.exp !== 'number' || Date.now() >= payload.exp * 1000;
    } catch (_) {
      return true;
    }
  }

  function clearSession() {
    window.sessionStorage.removeItem(TOKEN_KEY);
  }

  function getToken() {
    return window.sessionStorage.getItem(TOKEN_KEY);
  }

  function redirectToLogin(reason) {
    const target = reason ? loginPath + '?session=' + encodeURIComponent(reason) : loginPath;
    window.location.replace(target);
  }

  function redirectToRole(role) {
    const page = rolePages[role];
    if (!page) {
      clearSession();
      redirectToLogin('invalid');
      return;
    }
    window.location.replace(contextPath + '/stitch/' + page);
  }

  async function request(pathname, options) {
    const token = getToken();
    if (!token || tokenIsExpired(token)) {
      clearSession();
      redirectToLogin('expired');
      throw new Error('Your PawCare session has expired. Please sign in again.');
    }

    const requestOptions = options || {};
    const headers = Object.assign({}, requestOptions.headers || {}, {
      Authorization: 'Bearer ' + token
    });
    const response = await fetch(contextPath + pathname, Object.assign({}, requestOptions, { headers }));
    if (response.status === 401) {
      clearSession();
      redirectToLogin('expired');
    }
    return response;
  }

  async function requireCurrentRole() {
    const requiredRole = document.documentElement.dataset.requiredRole;
    if (!requiredRole) return;

    const token = getToken();
    if (!token || tokenIsExpired(token)) {
      clearSession();
      redirectToLogin('expired');
      return;
    }

    try {
      const response = await fetch(contextPath + '/api/auth/me', {
        method: 'GET',
        headers: { Accept: 'application/json', Authorization: 'Bearer ' + token }
      });
      if (response.status === 401 || response.status === 403) {
        clearSession();
        redirectToLogin('expired');
        return;
      }
      if (!response.ok) {
        redirectToLogin('verify');
        return;
      }

      const user = await response.json();
      if (!user || user.active !== true || !Object.prototype.hasOwnProperty.call(rolePages, user.role)) {
        clearSession();
        redirectToLogin('invalid');
        return;
      }
      window.PawCareAuth.currentUser = user;
      if (user.role !== requiredRole) {
        redirectToRole(user.role);
        return;
      }

      document.documentElement.classList.remove('pawcare-auth-pending');
    } catch (_) {
      redirectToLogin('verify');
    }
  }

  function logout() {
    clearSession();
    window.location.replace(contextPath + '/stitch/pawcare_public_landing_page/');
  }

  if (document.documentElement.dataset.requiredRole) {
    document.documentElement.classList.add('pawcare-auth-pending');
    document.addEventListener('DOMContentLoaded', requireCurrentRole, { once: true });
  }
  document.addEventListener('click', function (event) {
    const logoutControl = event.target.closest('[data-auth-logout]');
    if (logoutControl) {
      event.preventDefault();
      logout();
    }
  });

  window.PawCareAuth = {
    getToken,
    saveToken: function (token) {
      if (typeof token !== 'string' || token.length === 0 || tokenIsExpired(token)) {
        throw new Error('The authentication response did not contain a valid session token.');
      }
      window.sessionStorage.setItem(TOKEN_KEY, token);
    },
    clearSession,
    logout,
    request,
    redirectToRole,
    currentUser: null
  };
})();
