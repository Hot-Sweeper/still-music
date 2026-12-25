// The playing song in the player bar, the full player and the panel beside the page: one module for
// three slots, told apart by the room they give it. It knows only still.state.
still.mount((root) => {
  const box = document.createElement('div');
  box.className = 'now';
  root.append(box);
  const button = (name, label, run) => {
    const b = document.createElement('button');
    b.type = 'button';
    b.textContent = label;
    b.title = name;
    b.addEventListener('click', run);
    return b;
  };
  const draw = () => {
    const s = still.state;
    box.classList.toggle('wide', innerWidth > innerHeight * 2);
    const cover = document.createElement('img');
    cover.alt = '';
    if (s.song?.cover) cover.src = s.song.cover;
    const words = document.createElement('p');
    const title = document.createElement('b');
    title.textContent = s.song?.title || '';
    words.append(title, document.createElement('br'), s.song?.artist || '');
    const line = document.createElement('input');
    line.type = 'range';
    line.max = String(s.duration || 1);
    line.value = String(s.position);
    line.addEventListener('change', () => still.act('seek', { to: Number(line.value) }));
    const row = document.createElement('div');
    row.append(
      button('Previous', '⏮', () => still.act('previous', {})),
      button('Play', s.playing ? '⏸' : '▶', () => still.act(s.playing ? 'pause' : 'play', {})),
      button('Next', '⏭', () => still.act('next', {})),
      button('Like', s.liked ? '★' : '☆', () => still.act('like', {})),
    );
    const next = document.createElement('small');
    next.textContent = s.next.map((x) => x.title).join(', ');
    box.replaceChildren(cover, words, row, line, next);
  };
  draw();
  still.on('state', draw);
  addEventListener('resize', draw);
});
