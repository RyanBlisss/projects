fn main() {
    let numbers = [12321, 8363638, 777777, 12345, -12321];
    for number in numbers {
        let result = Solution::is_palindrome(number);
        if result {
            println!("{} is a palindrome.", number);
            continue;
        }
        println!("{} is not a palindrome.", number);
    }
}

struct Solution;

impl Solution {
    pub fn is_palindrome(x: i32) -> bool {
        let strnumber = x.to_string();
        let reversed = strnumber.chars().rev().collect::<String>();
        strnumber == reversed
        // x.to_string() == x.to_string().chars().rev().collect::<String>()
    }
}
