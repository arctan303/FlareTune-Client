//! Localized HTML result pages for the Google OAuth loopback listener.
//!
//! Five UI languages x two outcomes. The `<html lang>` attribute follows the
//! language tag sent by the webview; unknown tags fall back to `en`.

const PAGE_STYLE: &str = concat!(
    "body{margin:0;min-height:100vh;display:grid;place-items:center;",
    "font-family:\"Segoe UI Variable\",\"Segoe UI\",system-ui,sans-serif;",
    "background:#f5f5f7;color:#18181b}",
    ".card{padding:32px 36px;border-radius:20px;background:#fff;border:1px solid rgba(0,0,0,.08);",
    "text-align:center;max-width:360px;box-shadow:0 16px 40px rgba(0,0,0,.08)}",
    "h1{margin:0 0 8px;font-size:20px;font-weight:600}",
    ".sub{margin:0;font-size:14px;color:#52525b;line-height:1.5}",
    "@media(prefers-color-scheme:dark){body{background:#131316;color:#f4f4f5}",
    ".card{background:#1b1b20;border-color:rgba(255,255,255,.08)}.sub{color:#a1a1aa}}"
);

/// (success title, success subtitle, failure title, failure subtitle)
const MESSAGES: [(&str, [&str; 4]); 5] = [
    ("zh-CN", [
        "登录已完成",
        "你可以关闭此标签页，返回 FlareTune 继续使用。",
        "授权未完成",
        "请返回 FlareTune 查看详情或重试。",
    ]),
    ("zh-Hant", [
        "登入已完成",
        "你可以關閉此分頁，返回 FlareTune 繼續使用。",
        "授權未完成",
        "請返回 FlareTune 查看詳情或重試。",
    ]),
    ("en", [
        "Sign-in complete",
        "You can close this tab and return to FlareTune.",
        "Authorization incomplete",
        "Return to FlareTune for details or try again.",
    ]),
    ("ja", [
        "ログインが完了しました",
        "このタブを閉じて、FlareTune に戻って続行できます。",
        "認証が完了しませんでした",
        "詳細を確認するか、再試行するには FlareTune に戻ってください。",
    ]),
    ("ko", [
        "로그인이 완료되었습니다",
        "이 탭을 닫고 FlareTune으로 돌아가 계속 사용할 수 있습니다.",
        "인증이 완료되지 않았습니다",
        "자세한 내용을 확인하거나 다시 시도하려면 FlareTune으로 돌아가세요.",
    ]),
];

fn locale_font(tag: &str) -> &'static str {
    match tag {
        "zh-CN" => "\"Segoe UI Variable\",\"Segoe UI\",\"Microsoft YaHei UI\",\"PingFang SC\",system-ui,sans-serif",
        "zh-Hant" => "\"Segoe UI Variable\",\"Segoe UI\",\"Microsoft JhengHei UI\",\"PingFang TC\",system-ui,sans-serif",
        "ja" => "\"Segoe UI Variable\",\"Segoe UI\",\"Yu Gothic UI\",\"Meiryo\",\"Hiragino Sans\",system-ui,sans-serif",
        "ko" => "\"Segoe UI Variable\",\"Segoe UI\",\"Malgun Gothic\",\"Apple SD Gothic Neo\",system-ui,sans-serif",
        _ => "\"Segoe UI Variable\",\"Segoe UI\",system-ui,sans-serif",
    }
}

fn resolve_messages(language: &str) -> (&'static str, [&'static str; 4]) {
    let normalized = language.trim().replace('_', "-").to_ascii_lowercase();
    let tag = if normalized == "zh" || normalized == "zh-cn" {
        "zh-CN"
    } else if normalized.starts_with("zh-hant") ||
        normalized.starts_with("zh-tw") ||
        normalized.starts_with("zh-hk") ||
        normalized.starts_with("zh-mo") ||
        normalized.contains("-141")
    {
        "zh-Hant"
    } else if normalized.starts_with("en") {
        "en"
    } else if normalized.starts_with("ja") {
        "ja"
    } else if normalized.starts_with("ko") {
        "ko"
    } else {
        "en"
    };
    MESSAGES
        .iter()
        .find(|(candidate, _)| *candidate == tag)
        .map(|(candidate, texts)| (*candidate, *texts))
        .unwrap_or(MESSAGES[2])
}

pub fn result_html(success: bool, language: &str) -> String {
    let (lang_tag, texts) = resolve_messages(language);
    let font = locale_font(lang_tag);
    let (title, subtitle) = if success {
        (texts[0], texts[1])
    } else {
        (texts[2], texts[3])
    };
    format!(
        r#"<!doctype html><html lang="{lang_tag}"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>FlareTune</title><style>{PAGE_STYLE}body{{font-family:{font}}}</style></head><body><div class="card"><h1>{title}</h1><p class="sub">{subtitle}</p></div></body></html>"#
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn renders_five_languages_for_both_outcomes() {
        for (tag, texts) in MESSAGES {
            let ok = result_html(true, tag);
            let fail = result_html(false, tag);
            assert!(ok.contains(&format!(r#"<html lang="{tag}">"#)));
            assert!(fail.contains(&format!(r#"<html lang="{tag}">"#)));
            assert!(ok.contains(texts[0]) && ok.contains(texts[1]));
            assert!(fail.contains(texts[2]) && fail.contains(texts[3]));
        }
    }

    #[test]
    fn unsupported_tag_falls_back_to_english() {
        assert!(result_html(true, "fr-FR").contains("Sign-in complete"));
    }

    #[test]
    fn regional_zh_hant_tags_use_traditional_font() {
        let html = result_html(true, "zh-Hant-TW");
        assert!(html.contains(r#"<html lang="zh-Hant">"#));
        assert!(html.contains("登入已完成"));
        assert!(html.contains("Microsoft JhengHei UI"));
    }
}
