//! What counts as one emoji. A reaction is drawn beside a message and told to the bot in
//! zerohead's own words, so nothing else may stand there.

/// A flag with its tags is the longest one, and a family of four has seven parts.
const MAX_CHARS: usize = 16;

/// The emoji as it is kept, or `None` when the text is not exactly one.
pub fn one_emoji(text: &str) -> Option<String> {
    let text = text.trim();
    let chars: Vec<char> = text.chars().collect();
    if chars.len() > MAX_CHARS || !is_one(&chars) {
        return None;
    }
    // Models often leave out the mark that makes these an emoji and not a black sign.
    if let [only] = chars[..]
        && "❤☺☹✌☝☀✔✖⚠❣".contains(only)
    {
        return Some(format!("{only}\u{fe0f}"));
    }
    Some(text.to_owned())
}

fn is_one(chars: &[char]) -> bool {
    match chars {
        [first, second] if is_flag_letter(*first) && is_flag_letter(*second) => return true,
        ['0'..='9' | '#' | '*', '\u{20e3}'] | ['0'..='9' | '#' | '*', '\u{fe0f}', '\u{20e3}'] => {
            return true;
        }
        _ => {}
    }
    !chars.is_empty() && chars.split(|c| *c == '\u{200d}').all(is_part)
}

/// One picture, with the marks that change its look.
fn is_part(chars: &[char]) -> bool {
    let Some((first, mut rest)) = chars.split_first() else {
        return false;
    };
    if !is_picture(*first) {
        return false;
    }
    if let ['\u{fe0f}', more @ ..] = rest {
        rest = more;
    }
    if let ['\u{1f3fb}'..='\u{1f3ff}', more @ ..] = rest {
        rest = more;
    }
    match rest {
        [] => true,
        // The flags of England, Scotland and Wales.
        [tags @ .., '\u{e007f}'] => {
            !tags.is_empty() && tags.iter().all(|c| ('\u{e0020}'..='\u{e007e}').contains(c))
        }
        _ => false,
    }
}

fn is_flag_letter(c: char) -> bool {
    ('\u{1f1e6}'..='\u{1f1ff}').contains(&c)
}

fn is_picture(c: char) -> bool {
    !is_flag_letter(c)
        && matches!(c,
            '\u{a9}' | '\u{ae}' | '\u{203c}' | '\u{2049}' | '\u{2122}' | '\u{2139}' | '\u{3030}'
            | '\u{303d}' | '\u{3297}' | '\u{3299}'
            | '\u{2190}'..='\u{21ff}' | '\u{2300}'..='\u{23ff}' | '\u{25a0}'..='\u{27bf}'
            | '\u{2934}'..='\u{2935}' | '\u{2b00}'..='\u{2bff}' | '\u{1f000}'..='\u{1faff}')
}

#[cfg(test)]
mod tests {
    use super::one_emoji;

    #[test]
    fn exactly_one_emoji_is_taken() {
        for good in [
            "👍",
            "👍🏽",
            "❤️",
            "🎉",
            "👨‍👩‍👧‍👦",
            "🏳️‍🌈",
            "🇩🇪",
            "1️⃣",
            "🏴󠁧󠁢󠁥󠁮󠁧󠁿",
            "✅",
            "❤️‍🔥",
        ] {
            assert_eq!(one_emoji(good).as_deref(), Some(good));
        }
        assert_eq!(one_emoji(" 👍\n").as_deref(), Some("👍"));
        assert_eq!(one_emoji("❤").as_deref(), Some("❤️"));
        for bad in [
            "",
            " ",
            "ok",
            "1",
            "👍👍",
            "👍 yes",
            "thumbsup",
            ":+1:",
            "\u{200d}",
            "👍\u{200d}",
            "🇩",
            "👍\n## Owner",
            "\u{fe0f}",
            "é",
            "<b>",
        ] {
            assert_eq!(one_emoji(bad), None, "{bad:?}");
        }
        assert_eq!(one_emoji(&"👩\u{200d}".repeat(20)), None);
    }
}
