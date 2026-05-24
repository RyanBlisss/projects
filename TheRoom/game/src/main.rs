mod audio;
mod items;
mod player;
mod renderer;
mod sanity;
mod world;

use glutin::{
    event::{DeviceEvent, ElementState, Event, KeyboardInput, VirtualKeyCode, WindowEvent,
            MouseButton},
    event_loop::{ControlFlow, EventLoop},
    window::WindowBuilder,
    ContextBuilder,
};
use nalgebra_glm as glm;
use std::collections::HashSet;
use std::time::Instant;

use audio::AudioManager;
use items::{Inventory, Item};
use player::Player;
use renderer::Shader;
use sanity::Sanity;
use world::World;

const VERT_SRC: &str = include_str!("shaders/basic.vert");
const FRAG_SRC: &str = include_str!("shaders/basic.frag");

struct GameState {
    player:    Player,
    world:     World,
    sanity:    Sanity,
    inventory: Inventory,
    items:     Vec<Item>,
    audio:     AudioManager,
    message:   Option<(String, Instant)>,
    keys:      HashSet<VirtualKeyCode>,
    mouse_captured: bool,
}

impl GameState {
    fn new() -> Self {
        let player = Player::new(glm::vec3(0.0, world::FLOOR_1, 0.0));
        let world  = World::new();
        let sanity = Sanity::new();

        // Scatter items across rooms
        let items = vec![
            // Keys hidden in each room — player must explore to find them
            Item::key(world::ROOM_HALL,    glm::vec3(-2.0, 0.5, -7.0)),
            Item::key(world::ROOM_BATH,    glm::vec3(-7.5, 0.5,  1.0)),
            Item::key(world::ROOM_BED_A,   glm::vec3( 0.5, 0.5,  9.0)),
            Item::key(world::ROOM_BED_B,   glm::vec3( 7.0, 0.5,  8.0)),
            Item::key(world::ROOM_KITCHEN, glm::vec3(-7.0, 0.5, -9.0)),
            Item::key(world::ROOM_DINING,  glm::vec3( 9.0, 0.5, -9.0)),
            Item::key(world::ROOM_F2_HALL, glm::vec3( 3.0, world::FLOOR_2 + 0.5, -8.0)),
            Item::key(world::ROOM_F2_BATH, glm::vec3(-7.5, world::FLOOR_2 + 0.5, 0.0)),
            Item::key(world::ROOM_F2_BED_A,glm::vec3( 0.0, world::FLOOR_2 + 0.5, 9.0)),
            Item::key(world::ROOM_F2_BED_B,glm::vec3( 7.0, world::FLOOR_2 + 0.5, 9.0)),
            // Sanity pills scattered around
            Item::pill(glm::vec3( 2.0, 0.5,  2.0)),
            Item::pill(glm::vec3(-3.0, 0.5, -8.0)),
            Item::pill(glm::vec3( 8.0, 0.5, -8.0)),
            Item::pill(glm::vec3( 1.0, world::FLOOR_2 + 0.5, 8.0)),
            // Special items
            Item::wind_up_toy(glm::vec3(-6.5, 0.5,  1.5)),
            Item::cd(glm::vec3(1.0, 0.5, -3.0)),
            Item::cd_player(glm::vec3(-2.0, 0.5, 3.5)),
        ];

        Self {
            player,
            world,
            sanity,
            inventory: Inventory::default(),
            items,
            audio: AudioManager::new(),
            message: None,
            keys: HashSet::new(),
            mouse_captured: false,
        }
    }

    fn show_message(&mut self, msg: impl Into<String>) {
        self.message = Some((msg.into(), Instant::now()));
    }

    fn try_interact(&mut self) {
        let eye   = self.player.eye_position();
        let range = self.player.interact_range;

        // Check item pickups
        for item in self.items.iter_mut() {
            if item.picked_up { continue; }
            let dist = glm::distance(&eye, &item.position);
            if dist <= range {
                item.picked_up = true;
                let label = item.label;
                self.inventory.add(item.kind.clone());
                self.show_message(format!("Picked up: {}", label));
                self.audio.play_pill_pickup();
                return;
            }
        }

        // Check door interaction
        if let Some(door_idx) = self.world.nearest_door(&eye, range) {
            let door = &self.world.doors[door_idx];
            if door.locked {
                let key_room = door.key_room_id;
                if self.inventory.use_key_for(key_room) {
                    self.world.open_door(door_idx);
                    self.sanity.permanent_hit();
                    self.audio.play_door_unlock();
                    self.show_message("The lock clicks open. Something feels different.");
                } else {
                    self.show_message("Locked. You need a key.");
                }
            } else if !door.open {
                self.world.open_door(door_idx);
                self.show_message("You push the door open.");
            }
        }
    }

    fn use_item(&mut self) {
        if self.inventory.use_pill() {
            if self.sanity.use_pill() {
                self.show_message("The pill helps. A little.");
                self.audio.play_pill_pickup();
            } else {
                // Pill wasted — return it
                self.inventory.add(items::ItemKind::SanityPill);
                self.show_message("Your mind is already as clear as it's going to get.");
            }
        } else {
            self.show_message("Nothing useful to use right now.");
        }
    }

    fn update(&mut self, dt: f32) {
        self.sanity.tick(dt);
        self.player.update(&self.keys, dt, &self.world.walls, Some(&self.world.stairs));

        // Heartbeat audio when sanity is low
        if self.sanity.is_critical() {
            self.audio.play_heartbeat(self.sanity.insanity());
        }
    }
}

fn main() {
    let event_loop = EventLoop::new();
    let wb = WindowBuilder::new()
        .with_title("The Room")
        .with_inner_size(glutin::dpi::LogicalSize::new(1280u32, 720u32))
        .with_resizable(true);

    let ctx = ContextBuilder::new()
        .with_depth_buffer(24)
        .with_vsync(true)
        .build_windowed(wb, &event_loop)
        .expect("Failed to create GL context");

    let ctx = unsafe { ctx.make_current().expect("Failed to make current") };

    gl::load_with(|s| ctx.get_proc_address(s) as *const _);

    unsafe {
        gl::Enable(gl::DEPTH_TEST);
        gl::Enable(gl::CULL_FACE);
        gl::CullFace(gl::BACK);
        gl::ClearColor(0.02, 0.02, 0.025, 1.0);
    }

    let shader = Shader::new(VERT_SRC, FRAG_SRC);

    let projection = glm::perspective(
        1280.0 / 720.0_f32,
        70_f32.to_radians(),
        0.05,
        200.0,
    );

    let mut state    = GameState::new();
    let mut last     = Instant::now();

    // Item indicator meshes (small cubes as stand-ins until real models exist)
    let item_meshes: Vec<renderer::Mesh> = state.items.iter().map(|item| {
        let p   = item.position;
        let s   = 0.12;
        let color = match &item.kind {
            items::ItemKind::Key { .. }   => glm::vec3(0.8, 0.7, 0.1),
            items::ItemKind::SanityPill   => glm::vec3(0.2, 0.8, 0.4),
            items::ItemKind::WindUpToy    => glm::vec3(0.7, 0.3, 0.1),
            items::ItemKind::Cd           => glm::vec3(0.6, 0.6, 0.9),
            items::ItemKind::CdPlayer     => glm::vec3(0.4, 0.4, 0.5),
        };
        let (v, i) = renderer::build_box(
            glm::vec3(p.x - s, p.y - s, p.z - s),
            glm::vec3(p.x + s, p.y + s, p.z + s),
        );
        renderer::Mesh::new(&v, &i, color)
    }).collect();

    event_loop.run(move |event, _, control_flow| {
        *control_flow = ControlFlow::Poll;

        match event {
            Event::WindowEvent { event: we, .. } => match we {
                WindowEvent::CloseRequested => *control_flow = ControlFlow::Exit,

                WindowEvent::KeyboardInput {
                    input: KeyboardInput { virtual_keycode: Some(key), state: ks, .. }, ..
                } => {
                    match ks {
                        ElementState::Pressed  => { state.keys.insert(key); }
                        ElementState::Released => { state.keys.remove(&key); }
                    }
                    if ks == ElementState::Pressed {
                        match key {
                            VirtualKeyCode::Escape => {
                                state.mouse_captured = false;
                                ctx.window().set_cursor_grab(false).ok();
                                ctx.window().set_cursor_visible(true);
                            }
                            VirtualKeyCode::E => state.try_interact(),
                            VirtualKeyCode::F => state.use_item(),
                            _ => {}
                        }
                    }
                }

                WindowEvent::MouseInput {
                    state: ElementState::Pressed,
                    button: MouseButton::Left, ..
                } => {
                    state.mouse_captured = true;
                    ctx.window().set_cursor_grab(true).ok();
                    ctx.window().set_cursor_visible(false);
                }

                WindowEvent::Resized(size) => {
                    ctx.resize(size);
                    unsafe { gl::Viewport(0, 0, size.width as i32, size.height as i32); }
                }
                _ => {}
            },

            Event::DeviceEvent { event: DeviceEvent::MouseMotion { delta: (dx, dy) }, .. } => {
                if state.mouse_captured {
                    state.player.apply_mouse(dx as f32, dy as f32);
                }
            }

            Event::MainEventsCleared => {
                let now = Instant::now();
                let dt  = now.duration_since(last).as_secs_f32().min(0.05);
                last = now;

                state.update(dt);

                // ── Render ───────────────────────────────────────────────────
                unsafe { gl::Clear(gl::COLOR_BUFFER_BIT | gl::DEPTH_BUFFER_BIT); }

                shader.use_program();
                shader.set_mat4("projection", &projection);
                shader.set_mat4("view",       &state.player.view_matrix());
                shader.set_vec3("lightPos",   &glm::vec3(0.0_f32, 2.5, 0.0));
                shader.set_vec3("lightColor", &glm::vec3(1.0_f32, 0.95, 0.85));
                shader.set_float("ambientStrength", lerp(0.08, 0.20, state.sanity.normalised()));
                shader.set_float("sanity",    state.sanity.normalised());

                let identity = glm::identity::<f32, 4>();

                // Draw rooms
                for room in &state.world.rooms {
                    shader.set_mat4("model", &identity);
                    shader.set_vec3("objectColor", &room.color);
                    room.mesh.draw();
                }

                // Draw doors
                for dm in &state.world.door_meshes {
                    shader.set_mat4("model", &identity);
                    let color = dm.mesh.color;
                    shader.set_vec3("objectColor", &color);
                    dm.mesh.draw();
                }

                // Draw items (not picked up)
                for (i, item) in state.items.iter().enumerate() {
                    if item.picked_up { continue; }
                    shader.set_mat4("model", &identity);
                    shader.set_vec3("objectColor", &item_meshes[i].color);
                    item_meshes[i].draw();
                }

                ctx.swap_buffers().unwrap();
            }
            _ => {}
        }
    });
}

fn lerp(a: f32, b: f32, t: f32) -> f32 { a + (b - a) * t }
