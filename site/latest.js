// The page is built with the newest release of the time. When a newer one is out, say so here
// without waiting for the site to be built again. Offline or rate-limited: the built page stays as it is.
fetch('https://api.github.com/repos/P6g9YHK6/Miroir/releases/latest')
  .then(r => r.ok ? r.json() : Promise.reject())
  .then(release => {
    const version = release.tag_name.replace(/^v/, '');
    const shown = document.querySelector('.version');
    if (!shown || shown.textContent === version) return;
    for (const el of document.querySelectorAll('.version')) el.textContent = version;
    // The notes list what changed under "What's new", one "- " line each
    const notes = (release.body || '').split(/^### /m).find(part => part.startsWith("What's new"));
    const lines = notes ? notes.split('\n').filter(line => line.startsWith('- ')).map(line => line.slice(2).trim()) : [];
    const list = document.getElementById('changes');
    if (!list || !lines.length) return;
    list.replaceChildren(...lines.map(text => Object.assign(document.createElement('li'), {textContent: text})));
  })
  .catch(() => {});
