fn main() {
    // let strs = vec!["dog".to_string(), "racecar".to_string(), "car".to_string()];
    let strs = vec![
        "flower".to_string(),
        "flow".to_string(),
        "flight".to_string(),
    ];
    let result = Solution::longest_common_prefix(strs);
    println!("Longest common prefix: {}", result);
}

struct Solution;

impl Solution {
    pub fn longest_common_prefix(strs: Vec<String>) -> String {
        let mut found = strs[0].as_str();
        for word in strs.iter() {
            if word.starts_with(found) {
                continue;
            }
            let word_chars = word.chars();
            let found_chars = found.chars();
            for i in 0..found.len() {
                // take the i_th char, if they match, we keep that i, once we find the first not
                // matching, we delete all from found until the end of found
                if word.len() <= i {
                    found = word
                }
                if word_chars.clone().nth(i) == found_chars.clone().nth(i) {
                    continue;
                } else {
                    found = found[0..i].as_ref();
                    break;
                }
            }
        }
        found.to_string()
    }
}
