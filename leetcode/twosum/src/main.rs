use std::collections::HashMap;

fn main() {
    let nums = vec![1, 2, 3, 4];
    let target = 5;
    let result = Solution::two_sum(&nums, target);
    println!("Two sum result:");
    println!("Input: nums = {:?}, target = {}", &nums, target);
    println!("{:?}", result);
}

struct Solution;

impl Solution {
    pub fn two_sum(nums: &[i32], target: i32) -> Vec<i32> {
        let mut map = HashMap::new();
        for (i, &cur_number) in nums.iter().enumerate() {
            let searchtarget = target - cur_number;
            if map.contains_key(&searchtarget) {
                println!("{} + {} = {}", cur_number, searchtarget, target,);
                return vec![i as i32, map[&searchtarget] as i32];
            } else {
                map.insert(cur_number, i);
            }
        }
        vec![]
    }
}
