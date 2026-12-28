(async function () {
  const heading = document.getElementById('auth-heading');
  const subtitle = document.getElementById('auth-subtitle');
  const form = document.getElementById('auth-form');
  const nameField = document.getElementById('display-name-field');
  const nameInput = document.getElementById('display-name');
  const emailInput = document.getElementById('email');
  const passwordInput = document.getElementById('password');
  const passwordHint = document.getElementById('password-hint');
  const submitBtn = document.getElementById('auth-submit');
  const errorBox = document.getElementById('auth-error');

  let mode = 'login';

  function showError(msg) {
    errorBox.textContent = msg;
    errorBox.classList.remove('hidden');
  }

  function clearError() {
    errorBox.classList.add('hidden');
    errorBox.textContent = '';
  }

  try {
    const status = await API.get('/api/auth/status');
    API.setCsrfToken(status.csrfToken);

    if (status.authenticated) {
      window.location.href = '/dashboard.html';
      return;
    }

    if (!status.hasUsers) {
      mode = 'register';
      heading.textContent = 'Create Owner Account';
      subtitle.textContent = 'Set up the administrator account for your private MeetingMinutes workspace.';
      nameField.classList.remove('hidden');
      nameInput.required = true;
      passwordHint.classList.remove('hidden');
      passwordInput.minLength = 10;
      passwordInput.autocomplete = 'new-password';
      submitBtn.textContent = 'Create Account & Continue';
    } else {
      mode = 'login';
      heading.textContent = 'Sign In';
      subtitle.textContent = 'Enter your credentials to access your meetings and recordings.';
      passwordInput.autocomplete = 'current-password';
      submitBtn.textContent = 'Sign In';
    }
    form.classList.remove('hidden');
  } catch (err) {
    heading.textContent = 'Server Unavailable';
    subtitle.textContent = 'Could not reach the backend API.';
    showError(err.message || 'Check that Spring Boot and MySQL are running.');
  }

  form.addEventListener('submit', async (e) => {
    e.preventDefault();
    clearError();

    const email = emailInput.value.trim();
    const password = passwordInput.value;
    const displayName = nameInput.value.trim();

    if (!email || !password) {
      showError('Please enter your email address and password.');
      return;
    }
    if (mode === 'register') {
      if (displayName.length < 2) {
        showError('Display name must be at least 2 characters.');
        return;
      }
      if (password.length < 10) {
        showError('Password must be at least 10 characters long.');
        return;
      }
    }

    submitBtn.disabled = true;
    const originalLabel = submitBtn.textContent;
    submitBtn.textContent = mode === 'register' ? 'Creating account…' : 'Signing in…';

    try {
      const data = mode === 'register'
        ? await API.post('/api/auth/register', { email, displayName, password })
        : await API.post('/api/auth/login', { email, password });
      API.setCsrfToken(data.csrfToken);
      window.location.href = '/dashboard.html';
    } catch (err) {
      showError(err.message || 'Authentication failed.');
      submitBtn.disabled = false;
      submitBtn.textContent = originalLabel;
    }
  });
})();
