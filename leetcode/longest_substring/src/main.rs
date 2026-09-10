fn main() {
    let stringilike: String = "fdsjlk".to_string();
    Solution::length_of_longest_substring(stringilike);
}

struct Solution;

impl Solution {
    pub fn length_of_longest_substring(s: String) -> i32 {
        let s_in_list: Vec<char> = s.chars().collect();
        println!("{:?}", s_in_list);
        3
    }
}
