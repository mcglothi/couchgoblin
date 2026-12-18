// Run two_tvs.py first. Use a new browser profile and the actual TV-hosted editor.
const { chromium } = require(process.env.PW || 'playwright')
const assert = require('node:assert/strict')

async function check() {
  const browser = await chromium.launch({ executablePath: process.env.CH })
  try {
    const context = await browser.newContext({ viewport: { width: 390, height: 844 } })
    for (const [port, name, fixture, pinned] of [
      [18731, 'Cinema', 'demo-cinema', false],
      [18732, 'Den', 'demo-den', false],
      [18731, 'Cinema', '', true],
      [18732, 'Den', '', false]
    ]) {
      const page = await context.newPage()
      page.setDefaultTimeout(6000)
      const origin = 'http://127.0.0.1:' + port
      await page.goto(origin + '/' + (fixture ? '#t=' + fixture : ''))
      await page.waitForFunction(room => document.body.innerText.includes(room), name)
      assert.equal(page.url(), origin + '/')
      await page.locator('[data-page="settings"]:visible').first().click()
      const pin = page.locator('[data-set-pin="hide_spoilers"]')
      if (fixture && await pin.getAttribute("aria-pressed") === "true") {
        await pin.click()
        await page.locator('[data-set-pin][aria-pressed="false"]').waitFor()
      }
      assert.equal(await pin.getAttribute('aria-pressed'), String(pinned))
      const count = await page.evaluate(() =>
        Object.keys(localStorage).filter(key => key.startsWith('couchgoblin.web.token.')).length)
      assert.equal(count, 1)
      if (name === 'Cinema' && fixture) {
        await pin.click()
        await page.locator('[data-set-pin][aria-pressed="true"]').waitFor()
      }
      console.log(name, fixture ? 'paired' : 'reopened', pinned ? 'pin retained' : 'unmodified')
      await page.close()
    }
  } finally {
    await browser.close()
  }
}

check().catch(error => {
  console.error(error)
  process.exitCode = 1
})
