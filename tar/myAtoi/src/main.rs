struct Solution;

impl Solution {
    pub fn my_atoi(s: String) -> i32 {
        1
    }
}

fn main() {
    let mystr = String::from("312");

    let result = Solution::my_atoi(mystr);
    let resultstr = result.to_string();

    println!("{}", resultstr.as_str());
}
