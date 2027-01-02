//! The apps an owner can connect, and nothing else (`plan/72`). The owner approves this list.
//! Each one signs in with a button: Composio provides its sign-in, so nobody registers anything.
//! Checked against Composio's own list (`docs.composio.dev/toolkits`) on 2027-01-02.

/// One approved app. The words are for people who are not developers.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ApprovedApp {
    /// Composio's name for it.
    pub slug: &'static str,
    pub name: &'static str,
    pub summary: &'static str,
    pub category: &'static str,
    /// Shown before anybody searches or opens a group.
    pub popular: bool,
}

const fn app(
    slug: &'static str,
    name: &'static str,
    summary: &'static str,
    category: &'static str,
    popular: bool,
) -> ApprovedApp {
    ApprovedApp {
        slug,
        name,
        summary,
        category,
        popular,
    }
}

const TALK: &str = "Email, chat and meetings";
const FILES: &str = "Files and notes";
const WORK: &str = "Tasks and projects";
const CUSTOMERS: &str = "Customers and money";
const MARKETING: &str = "Marketing and social";
const MAKING: &str = "Design and software";

/// To take an app away or add one, change only this list. What is connected already keeps working.
#[rustfmt::skip]
pub const APPROVED_APPS: [ApprovedApp; 50] = [
    app("gmail", "Gmail", "Read, sort and send email", TALK, true),
    app("googlecalendar", "Google Calendar", "See and plan meetings", TALK, true),
    app("slack", "Slack", "Read channels and send messages", TALK, true),
    app("outlook", "Outlook", "Microsoft email and calendar", TALK, false),
    app("microsoft_teams", "Microsoft Teams", "Chats, channels and meetings", TALK, false),
    app("discordbot", "Discord", "Read and post on your server", TALK, false),
    app("zoom", "Zoom", "Plan meetings and read recordings", TALK, false),
    app("calendly", "Calendly", "See who booked time with you", TALK, false),

    app("googledrive", "Google Drive", "Find, read and add files", FILES, true),
    app("notion", "Notion", "Read and write pages and notes", FILES, true),
    app("googledocs", "Google Docs", "Write and edit documents", FILES, false),
    app("googlesheets", "Google Sheets", "Read and fill in spreadsheets", FILES, false),
    app("googleslides", "Google Slides", "Make and edit slides", FILES, false),
    app("one_drive", "OneDrive", "Find, read and add files", FILES, false),
    app("excel", "Excel", "Read and fill in workbooks", FILES, false),
    app("share_point", "SharePoint", "Your company's sites and files", FILES, false),
    app("dropbox", "Dropbox", "Find, read and share files", FILES, false),
    app("confluence", "Confluence", "Read and write team pages", FILES, false),
    app("airtable", "Airtable", "Read and change your tables", FILES, false),

    app("linear", "Linear", "Issues and projects", WORK, true),
    app("trello", "Trello", "Boards, lists and cards", WORK, false),
    app("asana", "Asana", "Tasks and projects", WORK, false),
    app("clickup", "ClickUp", "Tasks, docs and time", WORK, false),
    app("jira", "Jira", "Issues, sprints and boards", WORK, false),
    app("monday", "monday.com", "Boards and items", WORK, false),
    app("todoist", "Todoist", "Your to-do lists", WORK, false),
    app("googletasks", "Google Tasks", "Your to-do lists", WORK, false),

    app("hubspot", "HubSpot", "Contacts, companies and deals", CUSTOMERS, true),
    app("salesforce", "Salesforce", "Leads, accounts and deals", CUSTOMERS, false),
    app("pipedrive", "Pipedrive", "Deals and contacts", CUSTOMERS, false),
    app("attio", "Attio", "Contacts, companies and deals", CUSTOMERS, false),
    app("intercom", "Intercom", "Conversations with customers", CUSTOMERS, false),
    app("zendesk", "Zendesk", "Support tickets", CUSTOMERS, false),
    app("stripe", "Stripe", "Payments, customers and invoices", CUSTOMERS, false),
    app("quickbooks", "QuickBooks", "Invoices, bills and reports", CUSTOMERS, false),

    app("linkedin", "LinkedIn", "Write posts", MARKETING, false),
    app("instagram", "Instagram", "Posts, comments and numbers", MARKETING, false),
    app("facebook", "Facebook", "Your Page's posts and comments", MARKETING, false),
    app("youtube", "YouTube", "Videos, comments and numbers", MARKETING, false),
    app("reddit", "Reddit", "Search, read and post", MARKETING, false),
    app("mailchimp", "Mailchimp", "Audiences and campaigns", MARKETING, false),
    app("google_analytics", "Google Analytics", "Visitors and what they do", MARKETING, false),
    app("google_search_console", "Google Search Console", "How people find your site", MARKETING, false),
    app("typeform", "Typeform", "Forms and their answers", MARKETING, false),

    app("github", "GitHub", "Code, issues and pull requests", MAKING, true),
    app("figma", "Figma", "Read designs and comments", MAKING, false),
    app("canva", "Canva", "Find, make and export designs", MAKING, false),
    app("miro", "Miro", "Boards and sticky notes", MAKING, false),
    app("gitlab", "GitLab", "Code, issues and merge requests", MAKING, false),
    app("sentry", "Sentry", "Errors in your software", MAKING, false),
];

/// The approved app with Composio's name `slug`, whatever its case.
pub fn approved_app(slug: &str) -> Option<&'static ApprovedApp> {
    let slug = slug.trim();
    APPROVED_APPS
        .iter()
        .find(|app| app.slug.eq_ignore_ascii_case(slug))
}

/// The one a bot means, which may write its name as people do (`Google Calendar`).
pub fn approved_app_named(words: &str) -> Option<&'static ApprovedApp> {
    let plain = |text: &str| {
        text.chars()
            .filter(|c| c.is_alphanumeric())
            .flat_map(char::to_lowercase)
            .collect::<String>()
    };
    let words = plain(words);
    APPROVED_APPS
        .iter()
        .find(|app| plain(app.slug) == words || plain(app.name) == words)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::HashSet;

    #[test]
    fn every_app_is_listed_once_with_plain_words_and_few_are_popular() {
        let slugs: HashSet<_> = APPROVED_APPS.iter().map(|app| app.slug).collect();
        let names: HashSet<_> = APPROVED_APPS.iter().map(|app| app.name).collect();
        assert_eq!(slugs.len(), APPROVED_APPS.len());
        assert_eq!(names.len(), APPROVED_APPS.len());
        assert_eq!(APPROVED_APPS.iter().filter(|app| app.popular).count(), 8);
        for app in &APPROVED_APPS {
            assert!(app.summary.len() <= 40, "{}", app.name);
            for word in app.summary.to_lowercase().split(' ') {
                assert!(
                    !["api", "token", "oauth", "mcp", "webhook", "server's", "key"].contains(&word),
                    "{} says {word}",
                    app.name
                );
            }
        }
    }

    #[test]
    fn an_app_is_found_as_people_write_it_and_others_are_not() {
        for words in ["Google Calendar", "googlecalendar", "google_calendar"] {
            assert_eq!(approved_app_named(words).unwrap().slug, "googlecalendar");
        }
        assert_eq!(approved_app_named("OneDrive").unwrap().slug, "one_drive");
        assert_eq!(approved_app("GMAIL").unwrap().name, "Gmail");
        assert!(approved_app("twitter").is_none());
        assert!(approved_app_named("").is_none());
    }
}
