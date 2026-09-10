fn main() {
    let romans = vec![
        "III".to_string(),
        "IV".to_string(),
        "IX".to_string(),
        "LVIII".to_string(),
        "MCMXCIV".to_string(),
    ];

    for roman in romans {
        let result = Solution::roman_to_int(roman.clone());
        println!("{} -> {}", roman, result);
    }
}

struct Solution;

impl Solution {
    pub fn roman_to_int(s: String) -> i32 {
        println!("{:?}", s.chars());
        let chars = s.chars().rev().collect::<Vec<char>>();
        let mut final_number = 0;
        let mut prev_value = 0;
        for c in chars {
            let value = match c {
                'I' => 1,
                'V' => 5,
                'X' => 10,
                'L' => 50,
                'C' => 100,
                'D' => 500,
                'M' => 1000,
                _ => 0, // Invalid character, can be handled as needed
            };

            if value < prev_value {
                final_number -= value;
            } else {
                final_number += value;
            }
            prev_value = value;
        }
        final_number
    }
}
