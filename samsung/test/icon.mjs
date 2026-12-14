// Draws shell/icon.png, the TV's home screen tile, with the Shield app's triangle. `node test/icon.mjs`
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import puppeteer from 'puppeteer-core';

const shell = join(import.meta.dirname, '../shell');
const font = readFileSync(join(shell, 'inter.woff2')).toString('base64');
const browser = await puppeteer.launch({ executablePath: process.env.CHROME || 'C:/Program Files/Google/Chrome/Application/chrome.exe', headless: true, defaultViewport: { width: 512, height: 423 } });
const page = await browser.newPage();
await page.setContent(`<style>@font-face{font-family:Inter;src:url(data:font/woff2;base64,${font});font-weight:100 900}
  body{margin:0;width:512px;height:423px;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:34px;background:radial-gradient(circle 420px at 0 100%,#1d1810,transparent),linear-gradient(120deg,#121212,#05060a);color:#f2f3f5;font:700 50px Inter;letter-spacing:-1px}</style>
  <svg width="150" height="164" viewBox="0 0 22 24"><path d="M3.4 2.9v18.2L20.4 12z" fill="#F0B429" stroke="#F0B429" stroke-width="1.6" stroke-linejoin="round"/></svg><div>Plex Reforged</div>`);
await page.evaluate(() => document.fonts.ready);
await page.screenshot({ path: join(shell, 'icon.png') });
await browser.close();
