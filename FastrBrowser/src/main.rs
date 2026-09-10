use anyhow::Result;
use crossterm::{
    event::{self, Event, KeyCode, KeyModifiers},
    execute,
    terminal::{disable_raw_mode, enable_raw_mode, EnterAlternateScreen, LeaveAlternateScreen},
};
use ratatui::{
    backend::CrosstermBackend,
    layout::{Constraint, Direction, Layout},
    style::{Color, Modifier, Style},
    text::{Line, Span},
    widgets::{Block, Borders, List, ListItem, ListState, Paragraph, Wrap},
    Terminal,
};
use std::io;

mod browser;
mod renderer;
mod tabs;

use browser::Browser;

fn main() -> Result<()> {
    // get URL from args if provided
    let url = std::env::args().nth(1);

    // setup terminal
    enable_raw_mode()?;
    let mut stdout = io::stdout();
    execute!(stdout, EnterAlternateScreen)?;
    let backend = CrosstermBackend::new(stdout);
    let mut terminal = Terminal::new(backend)?;

    let mut browser = Browser::new();

    if let Some(u) = url {
        browser.open(&u);
    }

    let result = run(&mut terminal, &mut browser);

    // cleanup
    disable_raw_mode()?;
    execute!(terminal.backend_mut(), LeaveAlternateScreen)?;
    terminal.show_cursor()?;

    result
}

fn run(terminal: &mut Terminal<CrosstermBackend<io::Stdout>>, browser: &mut Browser) -> Result<()> {
    let mut count_buf = String::new(); // for 20j, 50k etc

    loop {
        terminal.draw(|f| browser.render(f))?;

        if let Event::Key(key) = event::read()? {
            // collect count prefix (e.g. "20" in "20j")
            if key.modifiers == KeyModifiers::NONE {
                match key.code {
                    KeyCode::Char(c)
                        if c.is_ascii_digit() && c != '0'
                            || !count_buf.is_empty() && c.is_ascii_digit() =>
                    {
                        count_buf.push(c);
                        continue;
                    }
                    _ => {}
                }
            }

            let count: usize = count_buf.parse().unwrap_or(1);
            count_buf.clear();

            match key.code {
                // ---- quit ----
                KeyCode::Char('q') if key.modifiers == KeyModifiers::NONE => break,

                // ---- scroll ----
                KeyCode::Char('j') => browser.scroll_down(count),
                KeyCode::Char('k') => browser.scroll_up(count),
                KeyCode::Char('g') if key.modifiers == KeyModifiers::NONE => {
                    // gg = top (second g handled inside browser)
                    browser.scroll_top();
                }
                KeyCode::Char('G') => browser.scroll_bottom(),

                // ---- navigation ----
                KeyCode::Char('H') => browser.back(),
                KeyCode::Char('L') => browser.forward(),

                // ---- open URL in current tab ----
                KeyCode::Char('o') => {
                    browser.prompt_open(terminal)?;
                }

                // ---- open URL in new tab ----
                KeyCode::Char('O') => {
                    browser.prompt_open_new_tab(terminal)?;
                }

                // ---- link hints ----
                KeyCode::Char('f') => {
                    browser.activate_hints(terminal)?;
                }

                // ---- search on page ----
                KeyCode::Char('/') => {
                    browser.prompt_search(terminal)?;
                }

                // ---- tab navigation ----
                KeyCode::Char('n') if key.modifiers == KeyModifiers::CONTROL => {
                    browser.next_tab();
                }
                KeyCode::Char('p') if key.modifiers == KeyModifiers::CONTROL => {
                    browser.prev_tab();
                }

                // ---- command mode ----
                KeyCode::Char(':') => {
                    let cmd = browser.prompt_command(terminal)?;
                    match cmd.as_str() {
                        "q" => browser.close_tab(),
                        "wq" => {
                            browser.save_session();
                            break;
                        }
                        s if s.starts_with("open ") => {
                            browser.open(s.trim_start_matches("open ").trim());
                        }
                        _ => {}
                    }
                    if browser.tabs.is_empty() {
                        break;
                    }
                }

                _ => {}
            }
        }
    }

    Ok(())
}
