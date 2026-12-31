import { z } from 'zod'

const text = z.string().min(1)
const link = z.object({ label: text, to: text })
const chapterIds = ['setup', 'teams', 'week', 'limits', 'library', 'away'] as const
const chapter = z.object({
  id: z.enum(chapterIds),
  headline: text,
  copy: text.optional(),
  more: text.optional(),
  link,
})

export const homeSchema = z.object({
  title: text,
  headline: text,
  lede: text,
  primary: link,
  explore: link,
  installGuide: link,
  stage: z.object({ headline: text, copy: text }),
  chapters: z.array(chapter).refine(
    chapters => chapters.map(chapter => chapter.id).join() === chapterIds.join(),
    'Expected setup, teams, week, limits, library and away in order',
  ),
  setup: z.array(z.object({ title: text, copy: text })).length(3),
  limits: z.array(z.object({ title: text, copy: text })).length(3),
  faq: z.object({
    title: text,
    items: z.array(z.object({ question: text, answer: text })),
    licenseQuestion: text,
  }),
  guides: z.object({ useCases: z.array(link), comparisons: z.array(link) }),
  closing: z.object({ headline: text, subcopy: text, primary: link, secondary: link }),
})

const system = z.enum(['linux', 'macos', 'windows'])
const download = z.object({
  system,
  heading: text,
  needs: text,
  guide: text,
  // The first file is the main button, the rest stand beside it.
  files: z.array(z.object({ label: text, short: text, href: z.string().regex(/^\/download\/desktop\/[a-z-]+$/) })).min(1),
  // What the system says before it opens the app, and why.
  verify: text.optional(),
  steps: z.array(text).min(1),
  note: text.optional(),
})
const command = z.object({
  label: z.string(),
  code: text,
  note: text.optional(),
  systems: z.array(system).optional(),
})

export const installSchema = z.object({
  status: text,
  start: z.object({
    title: text,
    code: text.optional(),
    commands: z.array(command).min(1).optional(),
    others: text.optional(),
    scripts: z.array(z.object({ label: text, href: z.enum(['/install.sh', '/install.ps1']) })).optional(),
    requires: text.optional(),
    text,
    note: text.optional(),
    link,
  }).refine(start => !(start.code && start.commands), 'Use code or commands'),
  // The desktop app, only in the words of the `desktop` switch.
  app: z.object({
    downloads: z.array(download).refine(
      downloads => downloads.map(download => download.system).join() === 'windows,macos,linux',
      'Expected windows, macos and linux in order',
    ),
    others: text,
    help: text,
    phone: text,
    phoneLink: text,
    phones: z.object({
      heading: text,
      android: z.object({ name: text, needs: text, label: text, steps: text }),
      iphone: z.object({ name: text, soon: text }),
      text,
      link,
    }),
    started: z.object({ heading: text, steps: z.array(text).min(1), link }),
    more: text,
    terminal: text,
    terminalText: text,
    closing: text,
  }).optional(),
})

export const sourceSchema = z.object({
  description: text,
  status: z.object({ lead: text, text }),
  trustSource: text,
  faqLicense: text,
  docsNotice: text.optional(),
  clone: text.optional(),
})

export const connectSchema = z.strictObject({ google: z.boolean() })

export const switchesSchema = z.strictObject({
  ready: z.boolean(),
  macos_windows: z.boolean(),
  desktop: z.boolean(),
}).refine(flags => flags.ready || !flags.macos_windows, 'macos_windows: true needs ready: true')
  .refine(flags => flags.macos_windows || !flags.desktop, 'desktop: true needs macos_windows: true')

export const markdownSchema = z.object({
  title: text,
  description: text,
  path: text.optional(),
  seo: z.object({ title: text.optional() }).optional(),
})

export const groupSchema = z.object({ title: text })

export function validate<T>(schema: z.ZodType<T>, input: unknown, file: string): T {
  const result = schema.safeParse(input)
  if (result.success) return result.data
  throw new Error(result.error.issues.map(issue =>
    `${file}${issue.path.length ? ':' + issue.path.join('.') : ''}: ${issue.message}`,
  ).join('\n'))
}

export type Install = z.infer<typeof installSchema>
export type InstallApp = NonNullable<Install['app']>
export type InstallCommand = z.infer<typeof command>
export type InstallSystem = z.infer<typeof system>
export type ChapterId = typeof chapterIds[number]
