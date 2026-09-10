use std::io::stdin;
use std::thread::sleep;
use std::time::Duration;

fn main() {
    println!("Enter the first number:");
    let x = input_number();
    println!("Enter the operator (+, -, *, /):");
    let op = input_str();
    println!("Enter the second number:");
    let y = input_number();
    let result = match op.as_str() {
        "+" => x + y,
        "-" => x - y,
        "*" => x * y,
        "/" => {
            if y == 0 {
                println!("Error: Division by zero is not allowed.");
                return;
            } else {
                x / y
            }
        }
        _ => {
            println!(
                "the fuck i know what happened. this should not be possible. WHAT HAVE YOU DONE?!"
            );
            return;
        }
    };
    println!("the result is: {}", result);
    println!("Press Enter to exit...");
    stdin().read_line(&mut String::new()).expect("");
}

fn input_number() -> i32 {
    let mut input_line = String::new();
    stdin()
        .read_line(&mut input_line)
        .expect("Failed to read line");
    let number = match input_line.trim().parse::<i32>() {
        Ok(num) => num,
        Err(_) => {
            println!("Invalid input. Please enter a valid integer.");
            sleep(Duration::from_millis(500)); // Optional: Add a small delay before prompting again
            input_line.clear();
            return input_number(); // Recursively call input() until a valid integer is entered
        }
    };
    println!("You entered: {}", number);
    input_line.clear();
    number
}

fn input_str() -> String {
    let mut input_line = String::new();
    stdin()
        .read_line(&mut input_line)
        .expect("Failed to read line");
    let output = match input_line.trim() {
        "+" => "+".to_string(),
        "-" => "-".to_string(),
        "*" => "*".to_string(),
        "/" => "/".to_string(),
        _ => {
            println!("Invalid operator. Please enter one of +, -, *, /.");
            sleep(Duration::from_millis(500)); // Optional: Add a small delay before prompting again
            input_line.clear();
            return input_str(); // Recursively call input() until a valid operator is entered
        }
    };
    input_line.clear();
    output
}
