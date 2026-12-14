import { keepAwake, player } from '../player/engine.js';
import { settings, signal } from '../store.js';
import { ALL, iptv } from './repository.js';

const MAX_RETRIES = 6;
/** No picture by now: try the stream another way. */
const START_MS = 15000;

/**
 * The channel that's playing, full screen or in the guide's window. It carries on while screens
 * change around it, so going between the two never loads it again.
 */
export const live = {
  channel: signal(null),
  /** {buffering, failed} */
  state: signal({ buffering: false, failed: false }),
  filter: ALL,
  list: [],
  last: null,

  get on() { return !!this.channel.value; },
  get index() { return this.channel.value ? this.list.findIndex((c) => c.key === this.channel.value.key) : -1; },

  /** Plays [channel]; Up and Down then go through [filter]'s channels. Already playing: it carries on. */
  open(channel, filter = ALL) {
    this.filter = filter;
    this.list = iptv.channels(filter) || [channel];
    if (!this.on || this.channel.value.key !== channel.key) this.tune(channel);
  },

  tune(channel) {
    if (this.on && this.channel.value.key !== channel.key) this.last = this.channel.value;
    this.retries = 0;
    this.streams = iptv.streams(channel);
    this.tried = 0;
    this.channel.value = channel;
    keepAwake(true);
    this.connect();
  },

  step(by) {
    const n = this.list.length;
    if (n) this.tune(this.list[(this.index + by + n) % n]);
  },

  connect() {
    const p = player();
    const stream = this.streams[this.tried % this.streams.length];
    clearTimeout(this.timer);
    this.state.value = { buffering: true, failed: false };
    const trouble = () => this.trouble();
    p.on = {
      ready: () => {
        clearTimeout(this.timer);
        this.retries = 0;
        this.streams = [stream]; // this is the one that plays here
        this.tried = 0;
        iptv.worked(stream);
        this.state.value = { buffering: false, failed: false };
      },
      buffering: (on) => { if (!this.state.value.failed) this.state.value = { buffering: on, failed: false }; },
      // A live stream never really ends: the provider closed the connection.
      ended: trouble,
      error: trouble,
      subtitle: (text, ms) => this.subtitle && this.subtitle(text, ms),
    };
    p.fill(false);
    p.rect(this.area);
    p.open(stream.url, { live: true, bufferMs: [4000, 6000, 10000][settings.get('liveBuffer')], userAgent: iptv.userAgent });
    this.timer = setTimeout(trouble, START_MS);
  },

  /** Tries the channel's other address first, then connects again quietly, waiting a little longer each time. */
  trouble() {
    clearTimeout(this.timer);
    this.tried += 1;
    if (this.tried < this.streams.length) {
      this.connect();
      return;
    }
    if (this.retries >= MAX_RETRIES) {
      player().stop();
      this.state.value = { buffering: false, failed: true };
      return;
    }
    this.retries += 1;
    this.state.value = { buffering: true, failed: false };
    this.timer = setTimeout(() => this.connect(), Math.min(1000 * this.retries, 4000));
  },

  /** Where the picture goes: {x, y, w, h}, or null for full screen. */
  place(area) {
    this.area = area;
    if (this.on) player().rect(area);
  },

  stop() {
    if (!this.on) return;
    clearTimeout(this.timer);
    player().on = {};
    player().stop();
    keepAwake(false);
    this.channel.value = null;
    this.state.value = { buffering: false, failed: false };
  },
};

// Another app came to the front: let go of the stream, and tune in again on the way back.
document.addEventListener('visibilitychange', () => {
  if (!live.on) return;
  if (document.hidden) {
    clearTimeout(live.timer);
    player().stop();
  } else live.tune(live.channel.value);
});
