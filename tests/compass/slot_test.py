from pathlib import Path
import os, subprocess
d=Path(__file__).resolve().parent
root=d.parents[1]
source=(root/'rustdesk-upstream/libs/scrap/src/android/ffi.rs').read_text(encoding='utf8')
part=source[source.index('struct VideoFrameSlot'):source.index('pub fn get_video_raw')].replace('log::trace!', 'println!')
test='''
use std::{sync::{Arc, Condvar, Mutex}, time::{Instant, Duration}};
''' + part + '''
fn main() {
 let slot = Arc::new(VideoFrameRaw::new("video", Duration::ZERO));
 let mut a: Arc<Vec<u8>> = Arc::new(Vec::new());
 let mut b: Arc<Vec<u8>> = Arc::new(Vec::new());
 let mut seq_a = 0u64;
 let mut seq_b = 0u64;
 let mut put = vec![1u8, 2, 3];

 // Disabled update is ignored.
 slot.update(put.as_mut_ptr(), put.len());
 assert!(slot.take(&mut a, &mut seq_a, Duration::ZERO).is_none());

 // Static join + no idle replay + second capturer gets latest frame.
 slot.set_enable(true, Some(true));
 slot.update(put.as_mut_ptr(), put.len());
 std::thread::sleep(Duration::from_millis(60));
 assert!(slot.take(&mut a, &mut seq_a, Duration::ZERO).is_some());
 assert_eq!(*a, put);
 assert!(slot.take(&mut a, &mut seq_a, Duration::ZERO).is_none());
 assert!(slot.take(&mut b, &mut seq_b, Duration::ZERO).is_some());
 assert_eq!(*b, put);

 // Latest-only overwrite.
 for x in 4..8 {
   put[0] = x;
   slot.update(put.as_mut_ptr(), put.len());
 }
 assert!(slot.take(&mut a, &mut seq_a, Duration::ZERO).is_some());
 assert_eq!(*a, vec![7, 2, 3]);

 // Zero-copy Arc sharing & spare buffer reuse (no extra allocations on steady state).
 let ptr_before = a.as_ptr();
 assert!(slot.take(&mut b, &mut seq_b, Duration::ZERO).is_some());
 assert_eq!(b.as_ptr(), ptr_before);

 // Stop, restart, reconfigure clear stale frames.
 slot.set_enable(false, Some(true));
 assert!(slot.take(&mut Arc::new(Vec::new()), &mut 0, Duration::ZERO).is_none());
 slot.set_enable(true, Some(true));
 assert!(slot.take(&mut Arc::new(Vec::new()), &mut 0, Duration::ZERO).is_none());
 slot.update(put.as_mut_ptr(), put.len());
 slot.set_enable(true, Some(true));
 assert!(slot.take(&mut Arc::new(Vec::new()), &mut 0, Duration::ZERO).is_none());

 // Condvar wakeup: producer delivers frame after 30 ms, consumer wakes << 500 ms.
 let slot_bg = Arc::clone(&slot);
 let t0 = Instant::now();
 let handle = std::thread::spawn(move || {
   std::thread::sleep(Duration::from_millis(30));
   let mut frame = vec![9u8, 8, 7, 6];
   slot_bg.update(frame.as_mut_ptr(), frame.len());
 });
 let mut c: Arc<Vec<u8>> = Arc::new(Vec::new());
 let mut seq_c = 0u64;
 assert!(slot.take(&mut c, &mut seq_c, Duration::from_millis(500)).is_some());
 let elapsed = t0.elapsed();
 assert!(elapsed < Duration::from_millis(250), "condvar wakeup too slow: {:?}", elapsed);
 assert_eq!(*c, vec![9, 8, 7, 6]);
 handle.join().unwrap();

 // Condvar instant abort on set_enable(false).
 let slot_stop = Arc::clone(&slot);
 let t1 = Instant::now();
 let h2 = std::thread::spawn(move || {
   std::thread::sleep(Duration::from_millis(25));
   slot_stop.set_enable(false, Some(true));
 });
 assert!(slot.take(&mut c, &mut seq_c, Duration::from_millis(500)).is_none());
 let stop_elapsed = t1.elapsed();
 assert!(stop_elapsed < Duration::from_millis(250), "disable wakeup too slow: {:?}", stop_elapsed);
 h2.join().unwrap();

 println!("PASS: VideoFrameRaw static join, zero-copy Arc, condvar wakeup ({:?}), stop wakeup ({:?})", elapsed, stop_elapsed);
}'''
(d/'slot.rs').write_text(test,encoding='utf8')
rustc=next((root/'.work/rustdesk-android/rustup/toolchains').glob('*/bin/rustc.exe'))
vc=next(Path(os.environ['ProgramFiles']).glob('Microsoft Visual Studio/*/*/VC/Auxiliary/Build/vcvars64.bat'))
(d/'slot.cmd').write_text(f'@call "{vc}" >nul && "{rustc}" slot.rs -o slot.exe && slot.exe\n')
subprocess.run(['cmd.exe','/c','slot.cmd'],check=True,cwd=d)