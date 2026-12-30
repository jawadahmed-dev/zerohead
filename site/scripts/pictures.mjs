import assert from 'node:assert/strict'
import { join } from 'node:path'
import { chromium } from 'playwright'

const pictures = {
  '/docs/get-started/sign-in': ['sign-in', 'approve-device'],
  '/docs/using-zerohead/account-and-devices': ['account-and-devices'],
  '/docs/using-zerohead/several-computers': ['switch-computer'],
}

export async function checkPictures(root, routes, files) {
  const browser = await chromium.launch({ channel: 'chrome' })
  try {
    const page = await browser.newPage({ javaScriptEnabled: false })
    await page.route('**/*', route => {
      const url = new URL(route.request().url())
      const file = routes.get(url.pathname) ?? url.pathname.slice(1)
      return url.origin === 'https://static.test' && files.has(file)
        ? route.fulfill({ path: join(root, file) }) : route.abort()
    })
    for (const width of [360, 1440]) {
      await page.setViewportSize({ width, height: 900 })
      for (const [path, names] of Object.entries(pictures)) {
        await page.goto('https://static.test' + path)
        for (const name of names) {
          const picture = page.locator(`.prose img[src="/pictures/${name}.png"]`)
          await picture.scrollIntoViewIfNeeded()
          const { alt, fits } = await picture.evaluate(async image => {
            await image.decode()
            const box = image.getBoundingClientRect()
            const text = image.closest('.prose').getBoundingClientRect()
            return { alt: image.alt.trim(), fits: box.width > 0 && box.height > 0 &&
              box.left >= Math.max(0, text.left) && box.right <= Math.min(innerWidth, text.right) }
          })
          assert.ok(alt && fits && await picture.isVisible(), `${name} at ${width}px`)
          console.log(`${width}px: ${name}.png: ${alt}`)
        }
      }
    }
  } finally {
    await browser.close()
  }
}
