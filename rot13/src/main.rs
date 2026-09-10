fn main() {
    let alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ ";

    let mut alphabet_shifted = String::new();
    for (i, _) in alphabet.chars().enumerate() {
        let index_i_want = (i + 13) % alphabet.len();
        let new_char = alphabet.chars().nth(index_i_want).unwrap();
        alphabet_shifted += &new_char.to_string();
    }

    println!("{alphabet_shifted}");

    print!("text: ");

    let mut s = String::new();
    inputfromuser(&mut s);

    let mut text_after = String::new();

    for c in s.chars() {
        if let Some(pos) = alphabet.chars().position(|x| x == c) {
            let new_char = alphabet_shifted.chars().nth(pos).unwrap();
            text_after += &new_char.to_string();
        } else {
            text_after += &c.to_string();
        }
    }

    println!("text after: {text_after}");
}

fn inputfromuser(buf: &mut String) {
    use std::io::{Write, stdin, stdout};

    let _ = stdout().flush();
    stdin()
        .read_line(buf)
        .expect("Did not enter a correct string");
    *buf = buf.trim_end().to_string();
}
