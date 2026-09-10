use ratatui::text::Line;

pub struct Tab {
    pub url: String,
    pub lines: Vec<Line<'static>>,
    pub links: Vec<String>,
    pub history: Vec<String>,
}

impl Tab {
    pub fn new(url: String, lines: Vec<Line<'static>>) -> Self {
        Self {
            url,
            lines,
            links: Vec::new(),
            history: Vec::new(),
        }
    }

    pub fn short_title(&self) -> String {
        if self.url.is_empty() {
            return "new tab".to_string();
        }
        let s = self
            .url
            .trim_start_matches("https://")
            .trim_start_matches("http://");
        if s.len() > 20 {
            format!("{}...", &s[..20])
        } else {
            s.to_string()
        }
    }
}

pub struct TabBar {
    pub tabs: Vec<Tab>,
    pub selected: usize,
}

impl TabBar {
    pub fn new() -> Self {
        Self {
            tabs: Vec::new(),
            selected: 0,
        }
    }

    pub fn push(&mut self, tab: Tab) {
        self.tabs.push(tab);
    }

    pub fn current(&self) -> Option<&Tab> {
        self.tabs.get(self.selected)
    }

    pub fn current_mut(&mut self) -> Option<&mut Tab> {
        self.tabs.get_mut(self.selected)
    }

    pub fn next(&mut self) {
        if !self.tabs.is_empty() {
            self.selected = (self.selected + 1) % self.tabs.len();
        }
    }

    pub fn prev(&mut self) {
        if !self.tabs.is_empty() {
            self.selected = self.selected.checked_sub(1).unwrap_or(self.tabs.len() - 1);
        }
    }

    pub fn select_last(&mut self) {
        if !self.tabs.is_empty() {
            self.selected = self.tabs.len() - 1;
        }
    }

    pub fn close_current(&mut self) {
        if !self.tabs.is_empty() {
            self.tabs.remove(self.selected);
            if self.selected >= self.tabs.len() && !self.tabs.is_empty() {
                self.selected = self.tabs.len() - 1;
            }
        }
    }
}
