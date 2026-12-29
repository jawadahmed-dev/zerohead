import assert from 'node:assert/strict'
import { cp, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import test from 'node:test'
import { siteRoot } from '../lib/build-config.ts'
import { conciseFeed, fullFeed, robots, sitemap } from '../lib/content/feeds.ts'
import { dropMissingPictures, expandClone, installerSelection, loadManifest, numericOrder, readMarkdown, registerPage, selectParts } from '../lib/content/load.ts'
import { compileMarkdown, formatFeedMarkdown, textOf } from '../lib/content/markdown.ts'
import { searchIndex } from '../lib/content/search.ts'

for (const [ready, everywhere, desktop, file, word, scripts] of [
  [false, false, false, '1.install-coming.md', 'coming.yml', []],
  [true, false, false, '1.install.md', 'ready.yml', ['/install.sh']],
  [true, true, false, '1.install-everywhere.md', 'ready-everywhere.yml', ['/install.sh', '/install.ps1']],
  [true, true, true, '1.install-desktop.md', 'desktop.yml', ['/install.sh', '/install.ps1']],
]) {
  test(`selects installer variants and serves one Install route (${ready}/${everywhere}/${desktop})`, async t => {
    const fixture = await mkdtemp(join(tmpdir(), 'zh-content-'))
    t.after(() => rm(fixture, { recursive: true, force: true }))
    await cp(join(siteRoot, 'content'), fixture, { recursive: true })
    await writeFile(join(fixture, 'installer.yml'), `ready: ${ready}\nmacos_windows: ${everywhere}\ndesktop: ${desktop}\n`)
    for (const repo of ['', 'https://example.com/org/repo']) {
      const manifest = loadManifest(fixture, { NUXT_PUBLIC_REPO_URL: repo })
      assert.equal(manifest.paths.length, 62)
      assert.equal(manifest.docs.length, 51)
      assert.equal(manifest.pages.get('/docs/using-zerohead/library').title, 'Library')
      assert.equal(manifest.pages.get('/docs/get-started/install').file, 'docs/1.get-started/' + file)
      assert.equal(manifest.installer.words, word)
      assert.deepEqual(manifest.installer.scripts, scripts)
      assert.equal(fullFeed(manifest).includes('Source: https://zerohead.app/docs/contributing/build-from-source'), Boolean(repo))
      assert.equal(conciseFeed(manifest).includes('https://zerohead.app/install.sh'), ready)
      assert.equal(fullFeed(manifest).includes('https://zerohead.app/install.ps1'), everywhere)
      const search = JSON.stringify(searchIndex(manifest))
      for (const feed of [conciseFeed(manifest), fullFeed(manifest)]) {
        for (const name of ['windows', 'macos', 'linux-deb', 'linux-rpm', 'linux-appimage']) {
          assert.equal(feed.includes('https://zerohead.app/download/desktop/' + name), desktop, name)
        }
        assert.equal(feed.includes('https://zerohead.app/download/android'), desktop)
        assert.doesNotMatch(feed, /^::/m)
      }
      assert.equal(search.includes('Open Anyway'), desktop)
      assert.equal(/desktop app (shows|signs|has)/i.test(search + fullFeed(manifest)), desktop)
      assert.doesNotMatch(search + fullFeed(manifest), /::(if|unless|end)|download-app/)
      assert.equal(manifest.pages.get('/privacy').body.includes('## The desktop app'), desktop)
    }
  })
}

test('rejects invalid, missing, duplicate, quoted and contradictory installer flags', () => {
  for (const [raw, message] of [
    ['ready: true\nmacos_windows: true', /installer.yml:desktop/],
    ['ready: true\nmacos_windows: false\ndesktop: true', /needs macos_windows: true/],
    ['ready: no\nmacos_windows: false', /installer.yml:ready/],
    ['ready: true', /installer.yml:macos_windows/],
    ['ready: "true"\nmacos_windows: false', /installer.yml:ready/],
    ['ready: false\nmacos_windows: true\ndesktop: false', /needs ready: true/],
    ['ready: true\nready: false\nmacos_windows: false', /installer.yml:/],
  ]) assert.throws(() => installerSelection(raw), message)
})

test('sorts numbered paths and rejects duplicate or reserved canonical routes', () => {
  assert.deepEqual(['12.one', '02.b', '1.a', '2.a', 'misc'].sort(numericOrder), ['1.a', '02.b', '2.a', '12.one', 'misc'])
  const pages = new Map()
  const draft = path => `---\ntitle: Test\ndescription: Description\n${path ? 'path: ' + path + '\n' : ''}---\n\n## Hello`
  const page = readMarkdown(draft(), 'docs/1.test/1.example.md')
  assert.equal(page.path, '/docs/test/example')
  registerPage(pages, page)
  assert.throws(() => registerPage(pages, readMarkdown(draft(page.path), 'docs/1.test/2.other.md')), /duplicate path/)
  assert.throws(() => registerPage(pages, readMarkdown(draft('/404'), 'docs/1.test/3.another.md')), /reserved or invalid path/)
  assert.throws(() => readMarkdown('---\ntitle: Test\n---', 'docs/1.test/4.bad.md'), /4.bad.md:description/)
})

test('keeps one side of a part that depends on the desktop switch', () => {
  const raw = 'Before\n::if-desktop\nOn\n::end-if\n::unless-desktop\nOff\n::end-if\nAfter'
  assert.equal(selectParts(raw, 'test.md', { desktop: true, google: false, analytics: false }), 'Before\nOn\nAfter')
  assert.equal(selectParts(raw, 'test.md', { desktop: false, google: false, analytics: true }), 'Before\nOff\nAfter')
  for (const [bad, message] of [
    ['::if-desktop\nOn', /test.md:1: Missing ::end-if/],
    ['On\n::end-if', /test.md:2: Unexpected ::end-if/],
    ['::if-desktop\n::unless-desktop\n::end-if', /test.md:2: Unexpected ::unless-desktop/],
  ]) assert.throws(() => selectParts(bad, 'test.md', { desktop: true, google: false, analytics: false }), message)
})

test('rejects malformed MDC with the source and line', () => {
  for (const [raw, message] of [
    ['::note\nContent', /test.md:1: Unclosed MDC directive/],
    ['\n::unexpected\n::', /test.md:2: Unknown MDC directive/],
    ['::clone-command\nContent\n::', /test.md:1: clone-command must be empty/],
    ['::note\n::clone-command\n::\n::', /test.md:2: MDC blocks cannot be nested/],
    ['::', /test.md:1: Unexpected MDC closing marker/],
  ]) assert.throws(() => compileMarkdown(raw, 'test.md'), message)
})

test('keeps fenced YAML, double colons and PowerShell literal', async () => {
  const dir = join(siteRoot, 'content/docs')
  const skills = readMarkdown(await readFile(join(dir, '2.using-zerohead/18.skills.md'), 'utf8'), 'docs/2.using-zerohead/18.skills.md')
  assert.match(textOf(skills.article), /---\nname: Cold outreach follow-up/)
  const install = readMarkdown(await readFile(join(dir, '1.get-started/1.install-everywhere.md'), 'utf8'), 'docs/1.get-started/1.install-everywhere.md')
  assert.match(textOf(install.article), /\[scriptblock\]::Create/)
  const fence = '~~~~text\n::note\n::unknown\n::\n~~~~'
  assert.equal(formatFeedMarkdown(fence, 'test.md', ''), fence)
  assert.match(textOf(compileMarkdown(fence, 'test.md').article), /::note\n::unknown\n::/)
})

test('expands public clone commands, omits them privately and parses note Markdown', () => {
  const repo = 'https://example.com/team/my-repo.git/'
  const clone = expandClone(repo, 'git clone {repo}.git\ncd {folder}')
  assert.equal(clone, 'git clone https://example.com/team/my-repo.git\ncd my-repo')
  assert.equal(expandClone('', 'git clone {repo}'), '')
  const md = '::note\n**Read** [the docs](/docs).\n::\n\n::clone-command\n::'
  const pub = compileMarkdown(md, 'test.md', clone).article.children
  assert.equal(pub[0].tagName, 'note')
  assert.equal(pub[0].children[0].children[0].tagName, 'strong')
  assert.equal(pub[1].tagName, 'clone-command')
  assert.equal(compileMarkdown(md, 'test.md').article.children.length, 1)
  assert.match(formatFeedMarkdown(md, 'test.md', clone), /> Note: \*\*Read\*\*/)
  assert.doesNotMatch(formatFeedMarkdown(md, 'test.md', clone), /^::/m)
})

test('preserves repeated and numeric heading IDs and keeps the search hierarchy', () => {
  const output = compileMarkdown('## 1.0 — Hello\n\n### Fixed\n\n### Fixed\n\n## Archive, restore, and delete', 'test.md')
  assert.deepEqual(output.article.children.map(heading => heading.properties.id),
    ['_10-hello', 'fixed', 'fixed-1', 'archive-restore-and-delete'])
  const manifest = loadManifest()
  const section = searchIndex(manifest).find(section => section.id.endsWith('#archive-restore-and-delete'))
  assert.deepEqual(section.titles, ['Companies and agents'])
})

test('emits seven ordered sections and uses a custom canonical site in every feed', () => {
  const site = 'https://example.test'
  const manifest = loadManifest(undefined, { NUXT_PUBLIC_SITE_URL: site + '///', NUXT_PUBLIC_REPO_URL: '' })
  for (const slug of ['agentic-gui', 'operator']) {
    const path = '/docs/using-zerohead/' + slug
    assert.ok(manifest.pages.has(path))
    for (const feed of [conciseFeed, fullFeed, sitemap]) assert.ok(feed(manifest).includes(site + path))
  }
  const complete = fullFeed(manifest)
  assert.deepEqual([...complete.matchAll(/^## (\d)\. (?:Product Summary|Installation Overview|Documentation|Use Cases|Architectural Comparisons|Changelog|Privacy Policy)/gm)].map(match => match[1]), '1234567'.split(''))
  assert.ok(complete.indexOf('### Company memory') < complete.indexOf('### OpenRouter'))
  assert.ok(complete.indexOf('### Solo founders') < complete.indexOf('### Budget-safe agent runs'))
  assert.match(complete, /\n$/)
  assert.doesNotMatch(complete, /^Source: https:\/\/zerohead\.app/m)
  assert.match(complete, /Source: https:\/\/example\.test\/docs\//)
  assert.match(conciseFeed(manifest), /\(https:\/\/example\.test\/docs\//)
  assert.equal([...sitemap(manifest).matchAll(/<loc>https:\/\/example\.test/g)].length, 62)
  assert.match(robots(manifest), /Sitemap: https:\/\/example\.test\/sitemap\.xml/)
})

test('names Google Analytics on the privacy page only when the build has it', () => {
  const privacy = env => loadManifest(undefined, env).pages.get('/privacy').body
  const without = privacy({})
  assert.match(without, /The site sets no cookies\./)
  assert.doesNotMatch(without, /Google Analytics|^::/m)
  const having = privacy({ GA_MEASUREMENT_ID: 'G-TEST000000' })
  assert.doesNotMatch(having, /sets no cookies\.|^::/m)
  assert.match(having, /Until you press \*\*Allow\*\*, nothing is loaded from Google/)
  assert.throws(() => loadManifest(undefined, { GA_MEASUREMENT_ID: 'GTM-ABC123' }), /not a measurement ID/)
})

test('names signing in with Google only when content/connect.yml says that Connect has it', async t => {
  const fixture = await mkdtemp(join(tmpdir(), 'zh-content-'))
  t.after(() => rm(fixture, { recursive: true, force: true }))
  await cp(join(siteRoot, 'content'), fixture, { recursive: true })
  for (const google of [false, true]) {
    await writeFile(join(fixture, 'connect.yml'), `google: ${google}\n`)
    const { pages } = loadManifest(fixture, {})
    assert.equal(pages.get('/docs/get-started/sign-in').body.includes('Continue with Google'), google)
    assert.equal(/sign in with Google/i.test(pages.get('/privacy').body), google)
  }
})

test('leaves the place of a picture out until the picture is there', () => {
  const raw = 'Before\n\n![Two screens](/pictures/two-screens.png)\n\nAfter\n'
  assert.equal(dropMissingPictures(raw, () => false), 'Before\n\nAfter\n')
  assert.equal(dropMissingPictures(raw, path => path === '/pictures/two-screens.png'), raw)
})
