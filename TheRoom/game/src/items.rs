use nalgebra_glm as glm;

#[derive(Debug, Clone, PartialEq)]
pub enum ItemKind {
    Key { room_id: usize },
    SanityPill,
    WindUpToy,
    Cd,
    CdPlayer,
}

#[derive(Debug, Clone)]
pub struct Item {
    pub kind: ItemKind,
    pub position: glm::Vec3,
    pub picked_up: bool,
    pub label: &'static str,
}

impl Item {
    pub fn key(room_id: usize, pos: glm::Vec3) -> Self {
        Self { kind: ItemKind::Key { room_id }, position: pos, picked_up: false, label: "Key" }
    }
    pub fn pill(pos: glm::Vec3) -> Self {
        Self { kind: ItemKind::SanityPill, position: pos, picked_up: false, label: "Sanity Pill" }
    }
    pub fn wind_up_toy(pos: glm::Vec3) -> Self {
        Self { kind: ItemKind::WindUpToy, position: pos, picked_up: false, label: "Wind-Up Toy" }
    }
    pub fn cd(pos: glm::Vec3) -> Self {
        Self { kind: ItemKind::Cd, position: pos, picked_up: false, label: "CD" }
    }
    pub fn cd_player(pos: glm::Vec3) -> Self {
        Self { kind: ItemKind::CdPlayer, position: pos, picked_up: false, label: "CD Player" }
    }
}

#[derive(Default)]
pub struct Inventory {
    pub items: Vec<ItemKind>,
}

impl Inventory {
    pub fn add(&mut self, kind: ItemKind) {
        self.items.push(kind);
    }

    pub fn has_key_for(&self, room_id: usize) -> bool {
        self.items.iter().any(|k| matches!(k, ItemKind::Key { room_id: id } if *id == room_id))
    }

    pub fn use_key_for(&mut self, room_id: usize) -> bool {
        if let Some(pos) = self.items.iter().position(|k| matches!(k, ItemKind::Key { room_id: id } if *id == room_id)) {
            self.items.remove(pos);
            return true;
        }
        false
    }

    pub fn has_pill(&self) -> bool {
        self.items.contains(&ItemKind::SanityPill)
    }

    pub fn use_pill(&mut self) -> bool {
        if let Some(pos) = self.items.iter().position(|k| k == &ItemKind::SanityPill) {
            self.items.remove(pos);
            return true;
        }
        false
    }

    pub fn has_cd(&self)        -> bool { self.items.contains(&ItemKind::Cd) }
    pub fn has_cd_player(&self) -> bool { self.items.contains(&ItemKind::CdPlayer) }

    pub fn summary(&self) -> Vec<String> {
        let mut counts: std::collections::HashMap<&str, usize> = Default::default();
        for item in &self.items {
            let label = match item {
                ItemKind::Key { .. }  => "Key",
                ItemKind::SanityPill  => "Sanity Pill",
                ItemKind::WindUpToy   => "Wind-Up Toy",
                ItemKind::Cd          => "CD",
                ItemKind::CdPlayer    => "CD Player",
            };
            *counts.entry(label).or_default() += 1;
        }
        let mut out: Vec<String> = counts.iter().map(|(k, v)| format!("{} x{}", k, v)).collect();
        out.sort();
        out
    }
}
