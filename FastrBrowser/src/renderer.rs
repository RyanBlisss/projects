use ratatui::{
    style::{Color, Modifier, Style},
    text::{Line, Span},
};
use scraper::{Html, Selector};

pub fn render_html(html: &str) -> Vec<Line<'static>> {
    let doc = Html::parse_document(html);
    let mut lines: Vec<Line<'static>> = Vec::new();

    let selectors: &[(&str, fn(String) -> Vec<Line<'static>>)] = &[
        ("h1", |t| {
            vec![
                Line::from(Span::styled(
                    t,
                    Style::default()
                        .fg(Color::Cyan)
                        .add_modifier(Modifier::BOLD),
                )),
                Line::from(""),
            ]
        }),
        ("h2", |t| {
            vec![
                Line::from(Span::styled(
                    t,
                    Style::default()
                        .fg(Color::Cyan)
                        .add_modifier(Modifier::BOLD),
                )),
                Line::from(""),
            ]
        }),
        ("h3", |t| {
            vec![
                Line::from(Span::styled(
                    format!("  {}", t),
                    Style::default().fg(Color::LightCyan),
                )),
                Line::from(""),
            ]
        }),
        ("p", |t| vec![Line::from(t), Line::from("")]),
        ("li", |t| vec![Line::from(format!("  • {}", t))]),
        ("pre", |t| {
            t.lines()
                .map(|l| {
                    Line::from(Span::styled(
                        format!("  {}", l.to_string()),
                        Style::default().fg(Color::Green),
                    ))
                })
                .collect()
        }),
        ("a", |t| {
            vec![Line::from(Span::styled(
                t,
                Style::default()
                    .fg(Color::Blue)
                    .add_modifier(Modifier::UNDERLINED),
            ))]
        }),
    ];

    for (sel_str, handler) in selectors {
        if let Ok(sel) = Selector::parse(sel_str) {
            for el in doc.select(&sel) {
                let text: String = el.text().collect::<Vec<_>>().join("").trim().to_string();
                if !text.is_empty() {
                    lines.extend(handler(text));
                }
            }
        }
    }

    if lines.is_empty() {
        let text: String = doc.root_element().text().collect::<Vec<_>>().join(" ");
        for chunk in text.split('\n') {
            let t = chunk.trim().to_string();
            if !t.is_empty() {
                lines.push(Line::from(t));
            }
        }
    }

    lines
}
