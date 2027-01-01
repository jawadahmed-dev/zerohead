// Makes public/favicon.svg from the design package's tokens, and public/og.png (the link preview) and
// public/today.png (the sample of the app) from the generated site. Run after `generate`, commit the
// three, and generate again:
//   node scripts/assets.mjs
import { readFile, writeFile } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'
import { chromium } from 'playwright'
import { localSite } from './local-site.mjs'

const design = fileURLToPath(new URL('../node_modules/@zerohead/design/', import.meta.url))
const pub = fileURLToPath(new URL('../public/', import.meta.url))
const css = await readFile(`${design}tokens.css`, 'utf8')

// The first look, Ashfall.
const block = start => css.slice(css.indexOf(start), css.indexOf('}', css.indexOf(start)))
const token = (text, name) => text.match(new RegExp(`--${name}:\\s*([^;]+);`))[1].trim()
const dark = block(':root {')
const light = block(':root[data-theme="light"]')

// The favicon: the mark on a tile, light or dark with the visitor's system.
const favicon = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24">
<style>
.tile{fill:${token(dark, 'page')}}.peaks{stroke:${token(dark, 'text')}}.dot{fill:${token(dark, 'water')}}
@media (prefers-color-scheme: light){.tile{fill:${token(light, 'page')}}.peaks{stroke:${token(light, 'text')}}.dot{fill:${token(light, 'water')}}}
</style>
<rect class="tile" width="24" height="24" rx="5"/>
<g transform="translate(2.4 2.6) scale(.8)"><path class="peaks" d="M2 19 8.5 7.5l3.5 6 3.5-7.5L22 19" fill="none" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"/><circle class="dot" cx="12" cy="7.2" r="2"/></g>
</svg>
`
await writeFile(`${pub}favicon.svg`, favicon)

const site = await localSite(fileURLToPath(new URL('../.output/public', import.meta.url)))
const browser = await chromium.launch()
try {
  const open = async options => {
    const page = await browser.newPage({ colorScheme: 'dark', reducedMotion: 'reduce', ...options })
    await page.goto(site.url, { waitUntil: 'networkidle' })
    return page
  }
  // The first screen without its links, 1200 x 630, with the name over the headline.
  const social = await open({ viewport: { width: 1200, height: 630 } })
  await social.evaluate(() => {
    document.querySelector('.hero h1').before(document.querySelector('.bar .brand'))
    document.querySelectorAll('.bar, .hero .acts, .hero-note, .hero .lede').forEach(element => element.remove())
    const style = new CSSStyleSheet()
    style.replaceSync(`.hero { min-height: 630px } .hero h1 { padding-top: 26px; font-size: 84px }
      .hero .brand { margin-top: 48px; font-size: 34px } .hero .mark { width: 42px; height: 42px }`)
    document.adoptedStyleSheets = [style]
  })
  await social.waitForTimeout(1500) // the characters are drawn one after the other
  await social.screenshot({ path: `${pub}og.png` })
  const sample = await open({ viewport: { width: 1440, height: 900 }, deviceScaleFactor: 1.5 })
  // The bar of the site stays at the top and would lie over it.
  await sample.evaluate(() => document.querySelector('.bar').remove())
  await sample.locator('.sample').scrollIntoViewIfNeeded()
  await sample.waitForTimeout(1500)
  await sample.locator('.sample').screenshot({ path: `${pub}today.png` })
} finally {
  await browser.close()
  await site.close()
}
console.log('Wrote public/favicon.svg, public/og.png and public/today.png')
