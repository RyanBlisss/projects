fn build_list(values: Vec<i32>) -> Option<Box<ListNode>> {
    let mut dummy = Box::new(ListNode::new(0));
    let mut tail = &mut dummy;

    for value in values {
        tail.next = Some(Box::new(ListNode::new(value)));
        tail = tail.next.as_mut().unwrap();
    }

    dummy.next
}

fn node_to_string(head: &Option<Box<ListNode>>) -> String {
    let mut cur = head.as_ref();
    let mut final_string = "".to_string();

    while let Some(node) = cur {
        println!("{}", node.val);
        cur = node.next.as_ref();
        final_string.push_str(&node.val.to_string());
    }

    final_string
}

// struct Solution;
//
// // Definition for singly-linked list.
// #[derive(PartialEq, Eq, Clone, Debug)]
// pub struct ListNode {
//     pub val: i32,
//     pub next: Option<Box<ListNode>>,
// }
//
// impl ListNode {
//     #[inline]
//     fn new(val: i32) -> Self {
//         ListNode { next: None, val }
//     }
// }
impl Solution {
    pub fn add_two_numbers(
        l1: Option<Box<ListNode>>,
        l2: Option<Box<ListNode>>,
    ) -> Option<Box<ListNode>> {
        let l1_as_string = node_to_string(&l1);
        let l2_as_string = node_to_string(&l2);

        let l1_reversed = l1_as_string.chars().rev().collect::<String>();
        let l2_reversed = l2_as_string.chars().rev().collect::<String>();

        let l1_as_i32: i32 = l1_reversed.parse().unwrap();
        let l2_as_i32: i32 = l2_reversed.parse().unwrap();

        let result = l1_as_i32 + l2_as_i32;

        let result_reverse: Vec<i32> = result
            .to_string()
            .chars()
            .rev()
            .map(|c| c.to_digit(10).unwrap() as i32)
            .collect();

        build_list(result_reverse)
    }
}
