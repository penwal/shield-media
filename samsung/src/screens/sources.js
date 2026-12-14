// Live TV sources: iptv/ui/SourcesScreens.kt.
import { iptv } from '../iptv/repository.js';
import { IptvError } from '../iptv/sources.js';
import { phoneTyping } from '../phone.js';
import { clear, h, icon } from '../ui/dom.js';
import { focus, vscroll } from '../ui/focus.js';
import { Page, nav } from '../ui/nav.js';
import { button, chip, dp, field, listItem, screenTitle } from '../ui/parts.js';

export class SourcesPage extends Page {
  start() {
    this.track = vscroll(h('div.list.vtrack', { style: 'width:45rem' }), dp(120), { onlyWhenHidden: true });
    this.head = h('div');
    this.el.append(this.head, h('div.vscroll', { style: 'top:8.5rem' }, this.track));
    this.on(iptv.sources, () => this.draw());
    this.on(iptv.sync, () => this.drawHead());
    this.draw();
  }

  resume() { this.draw(); }

  drawHead() {
    const s = iptv.sync.value;
    clear(this.head, screenTitle('Live TV sources', s.is === 'idle' ? 'Xtream Codes accounts and M3U playlists' : `${s.name}: ${s.step}${s.is === 'running' ? '…' : ''}`));
  }

  draw() {
    this.drawHead();
    const had = focus.current && this.track.contains(focus.current) ? focus.current._name : null;
    const named = (name, el) => Object.assign(el, { _name: name });
    const active = iptv.activeId;
    const now = iptv.source;
    clear(this.track,
      named('add', listItem('Add a source', { sub: 'Xtream Codes login or M3U playlist URL', ok: () => nav.push(new AddSourcePage()) })),
      iptv.sources.value.map((s) => named(`s${s.id}`, listItem(s.name, {
        sub: [s.type === 'xtream' ? 'Xtream Codes' : 'M3U', `${s.count} channels`, s.lastSync && `updated ${new Date(s.lastSync).toLocaleTimeString('en-US', { hour: 'numeric', minute: '2-digit' })}`].filter(Boolean).join('  ·  '),
        selected: s.id === active, trail: s.id === active && icon('check'),
        ok: () => {
          iptv.setActive(s.id);
          this.draw();
        },
        long: () => iptv.refresh(s.id),
      }))),
      now && h('div.body-s.faint', { style: 'padding:.75rem 1rem 0' }, 'Select a source to use it for Live TV. Hold OK to refresh it now.'),
      now && h('div.btns', { style: 'padding:1rem .5rem', 'data-row': true }, named('refresh', button('Refresh now', () => iptv.refresh(now.id))), named('remove', button(`Remove "${now.name}"`, () => iptv.remove(now.id)))));
    const all = [...this.track.querySelectorAll('.f')];
    const same = all.find((e) => e._name === had) || all[0];
    if (!this.active) this.focused = same;
    else if (!nav.menuOpen) focus.set(same, { instant: true });
  }
}

export class AddSourcePage extends Page {
  start() {
    this.type = 'xtream';
    this.values = { name: '', url: '', username: '', password: '', epgUrl: '' };
    this.chips = h('div.filters', { style: 'padding:.5rem 3.5rem', 'data-row': true });
    this.fields = h('div.fields');
    this.note = h('div.body-l');
    this.add = button('Add source', () => this.save(), { primary: true });
    this.phone = phoneTyping((f) => this.received(f));
    this.hint = h('div.body-s.muted', null, "Scan with your phone's camera, fill in the form there and tap Send. Works on Wi-Fi or mobile data.");
    const track = vscroll(h('div.vtrack', { style: 'padding-bottom:4rem' }, screenTitle('Add a source', "Your provider's details are stored only on this TV."), this.chips,
      h('div.form', null, this.fields, this.phone && h('div.phone', null, h('div.title-m', null, 'Easier on your phone'), this.phone.qr, this.hint))), dp(180), { onlyWhenHidden: true });
    this.el.append(h('div.vscroll', null, track));
    this.on(iptv.sync, (s) => this.busy && s.is === 'running' && this.say(`${s.step}…`));
    this.draw();
    this.claim(this.chips.firstChild);
  }

  draw() {
    const was = focus.current && this.chips.contains(focus.current);
    const pick = (type, label) => chip(label, () => {
      this.type = type;
      this.draw();
    }, { selected: this.type === type });
    clear(this.chips, pick('xtream', 'Xtream Codes'), pick('m3u', 'M3U playlist'));
    const text = (key, label, placeholder, password) => field(label, { value: this.values[key], placeholder, password, onInput: (v) => { this.values[key] = v; } });
    clear(this.fields, text('name', 'Name', 'e.g. My provider'),
      this.type === 'xtream' ? [text('url', 'Server', 'http://example.com:8080'), text('username', 'Username'), text('password', 'Password', '', true)] : text('url', 'Playlist URL', 'http://…/playlist.m3u'),
      text('epgUrl', 'TV guide URL (optional)', "Uses the source's own guide when left empty"), this.note,
      h('div.btns', { 'data-row': true }, this.add, button('Cancel', () => nav.closePage(this))));
    if (was) focus.set(this.chips.children[this.type === 'xtream' ? 0 : 1]);
  }

  say(text, bad) {
    this.note.className = `body-l ${bad ? 'accent' : 'muted'}`;
    this.note.textContent = text;
  }

  /** Details typed on a phone fill the form in and connect straight away. */
  received(f) {
    if (f.kind !== 'iptv-source') return;
    this.type = f.type === 'm3u' ? 'm3u' : 'xtream';
    this.values = { name: f.name || '', url: f.url || '', username: f.username || '', password: f.password || '', epgUrl: f.epg || '' };
    this.hint.className = 'body-s accent';
    this.hint.textContent = 'Got your details from your phone.';
    this.draw();
    if (!this.active) return;
    focus.set(this.add);
    this.save();
  }

  async save() {
    const v = this.values;
    const url = v.url.trim();
    if (this.busy || !url) return;
    this.busy = true;
    this.add.lastChild.textContent = 'Connecting…';
    this.say('Connecting…');
    const xtream = this.type === 'xtream';
    try {
      await iptv.add({
        type: this.type,
        name: v.name.trim() || (xtream ? 'Xtream' : 'Playlist'),
        url: /^http/i.test(url) ? url : `http://${url}`,
        ...(xtream ? { username: v.username.trim(), password: v.password } : {}),
        epgUrl: v.epgUrl.trim() || null,
      });
      nav.closePage(this);
    } catch (e) {
      this.say(e instanceof IptvError ? e.message : "Couldn't add this source.", true);
    }
    this.busy = false;
    this.add.lastChild.textContent = 'Add source';
  }

  close() { if (this.phone) this.phone.stop(); }
}
