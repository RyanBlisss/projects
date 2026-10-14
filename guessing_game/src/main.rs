use std::fs::File;

fn main() {
    match File::open("hello.txt") {
        Ok(file) => file,
        Err(e) => {
            panic!("Error opening file: {}", e);
        }
    };
}
