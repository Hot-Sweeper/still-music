// The section tabs and the head of the library as big words.
still.mount((root) => {
  const bar = document.createElement('nav');
  bar.className = 'words';
  root.append(bar);
  const word = (title, on, run) => {
    const b = document.createElement('button');
    b.type = 'button';
    b.textContent = title;
    if (on) b.setAttribute('aria-current', 'true');
    b.addEventListener('click', run);
    return b;
  };
  const draw = () => {
    const s = still.state;
    const items = s.tabs
      ? s.tabs.map((t, i) => word(t.title, i === s.active, () => still.act('open', { id: t.id })))
      : [
        word('♫', s.open === 'home', () => still.act('open', { id: 'home' })),
        ...(s.narrow ? [] : s.filters).map((f) => word(f.title, f.id === s.filter, () => still.act('filter', { id: f.id }))),
        ...(s.narrow ? [] : s.sorts).map((o) => word(o.title, o.id === s.sort, () => still.act('sort', { id: o.id }))),
      ];
    bar.replaceChildren(...items);
  };
  draw();
  still.on('state', draw);
});
