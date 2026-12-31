//! beatbridge — relay for Metrolist beat signals.
//!
//! The phone (Metrolist, CoverBassPulse detectors) sends one UDP packet per FFT
//! capture to this program. beatbridge validates each packet and forwards it
//! unchanged to an ESP8266 LED controller, optionally also printing `$BASS
//! $KICK $ONSET $SNARE` lines to stdout and/or serving them as JSON lines over
//! TCP. It contains NO audio analysis: it only moves the phone's numbers.
//!
//! Packet format (24 bytes, little-endian) — shared contract with the phone
//! streamer and the ESP firmware:
//!   offset 0   u16  magic 0x4D42 ("MB")
//!   offset 2   u16  flags (bit 0: stillCapturing)
//!   offset 4   u32  seq (capture counter; gaps = dropped packets)
//!   offset 8   f32  bass   smoothedBass 0..1 (cover-pulse level)
//!   offset 12  f32  kick   kickEnv 0..1 (kick-only envelope)
//!   offset 16  f32  onset  onsetEnv 0..1 (1 per kick crossing, ~200ms decay)
//!   offset 20  f32  snare  snareEnv 0..1 (1 per snare hit, ~200ms decay)
//!
//! Usage:
//!   beatbridge --listen 9876 --esp 192.168.1.50:3535 [--stdout] [--tcp 9877]
//!   beatbridge --selftest

use std::io::Write;
use std::net::{Shutdown, TcpListener, UdpSocket};
use std::process::exit;
use std::thread;
use std::time::{Duration, Instant};

const MAGIC: u16 = 0x4D42;
const PACKET_SIZE: usize = 24;
const DEFAULT_LISTEN_PORT: u16 = 9876;
const IDLE_TIMEOUT: Duration = Duration::from_secs(1);
const READ_TIMEOUT_SLICE: Duration = Duration::from_millis(100);

#[derive(Clone, Copy)]
struct BeatPacket {
    flags: u16,
    seq: u32,
    bass: f32,
    kick: f32,
    onset: f32,
    snare: f32,
}

impl BeatPacket {
    fn parse(buf: &[u8]) -> Option<BeatPacket> {
        if buf.len() != PACKET_SIZE {
            return None;
        }
        let magic = u16::from_le_bytes([buf[0], buf[1]]);
        if magic != MAGIC {
            return None;
        }
        let f32_at = |off: usize| f32::from_le_bytes([buf[off], buf[off + 1], buf[off + 2], buf[off + 3]]);
        Some(BeatPacket {
            flags: u16::from_le_bytes([buf[2], buf[3]]),
            seq: u32::from_le_bytes([buf[4], buf[5], buf[6], buf[7]]),
            bass: f32_at(8),
            kick: f32_at(12),
            onset: f32_at(16),
            snare: f32_at(20),
        })
    }

    fn to_bytes(&self) -> [u8; PACKET_SIZE] {
        let mut out = [0u8; PACKET_SIZE];
        out[0..2].copy_from_slice(&MAGIC.to_le_bytes());
        out[2..4].copy_from_slice(&self.flags.to_le_bytes());
        out[4..8].copy_from_slice(&self.seq.to_le_bytes());
        out[8..12].copy_from_slice(&self.bass.to_le_bytes());
        out[12..16].copy_from_slice(&self.kick.to_le_bytes());
        out[16..20].copy_from_slice(&self.onset.to_le_bytes());
        out[20..24].copy_from_slice(&self.snare.to_le_bytes());
        out
    }

    fn still_capturing(&self) -> bool {
        self.flags & 1 != 0
    }

    fn stdout_line(&self) -> String {
        format!(
            "{:.4} {:.4} {:.4} {:.4}",
            self.bass, self.kick, self.onset, self.snare
        )
    }

    fn json_line(&self) -> String {
        format!(
            "{{\"seq\":{},\"bass\":{:.4},\"kick\":{:.4},\"onset\":{:.4},\"snare\":{:.4},\"capturing\":{}}}",
            self.seq,
            self.bass,
            self.kick,
            self.onset,
            self.snare,
            self.still_capturing()
        )
    }
}

const ZERO_PACKET: BeatPacket = BeatPacket {
    flags: 0,
    seq: 0,
    bass: 0.0,
    kick: 0.0,
    onset: 0.0,
    snare: 0.0,
};

struct Args {
    listen_port: u16,
    esp: Option<String>,
    stdout: bool,
    tcp_port: Option<u16>,
    selftest: bool,
}

fn parse_args() -> Args {
    let mut args = Args {
        listen_port: DEFAULT_LISTEN_PORT,
        esp: None,
        stdout: false,
        tcp_port: None,
        selftest: false,
    };
    let argv: Vec<String> = std::env::args().skip(1).collect();
    let mut i = 0;
    while i < argv.len() {
        match argv[i].as_str() {
            "--listen" => {
                i += 1;
                args.listen_port = argv.get(i).and_then(|s| s.parse().ok()).unwrap_or_else(|| {
                    eprintln!("--listen needs a port number");
                    exit(2);
                });
            }
            "--esp" => {
                i += 1;
                args.esp = argv.get(i).cloned();
                if args.esp.is_none() {
                    eprintln!("--esp needs ip:port");
                    exit(2);
                }
            }
            "--stdout" => args.stdout = true,
            "--tcp" => {
                i += 1;
                args.tcp_port = argv.get(i).and_then(|s| s.parse().ok());
                if args.tcp_port.is_none() {
                    eprintln!("--tcp needs a port number");
                    exit(2);
                }
            }
            "--selftest" => args.selftest = true,
            "-h" | "--help" => {
                println!(
                    "beatbridge — Metrolist beat-signal relay\n\n\
                     usage:\n  beatbridge --listen <port> --esp <ip:port> [--stdout] [--tcp <port>]\n  beatbridge --selftest\n\n\
                     Receives 24-byte UDP beat packets from the phone on --listen (default {DEFAULT_LISTEN_PORT}),\n\
                     forwards valid ones unchanged to --esp, and optionally mirrors them to stdout / TCP JSON lines.\n\
                     On >1s of silence it forwards one zero packet (capturing=0) so receivers fade to idle."
                );
                exit(0);
            }
            other => {
                eprintln!("unknown argument: {other} (try --help)");
                exit(2);
            }
        }
        i += 1;
    }
    args
}

fn run_selftest() -> ! {
    // Round-trip: build known packets, serialise, parse back, compare bit-for-bit.
    let cases = [
        BeatPacket { flags: 1, seq: 42, bass: 0.5, kick: 0.25, onset: 1.0, snare: 0.0 },
        BeatPacket { flags: 0, seq: u32::MAX, bass: 0.0, kick: 0.0, onset: 0.0, snare: 0.0 },
        BeatPacket { flags: 1, seq: 7, bass: 0.123456, kick: 0.987654, onset: 0.333333, snare: 0.777777 },
    ];
    for (n, p) in cases.iter().enumerate() {
        let bytes = p.to_bytes();
        let back = BeatPacket::parse(&bytes).expect("parse failed");
        assert_eq!(back.flags, p.flags, "case {n}: flags");
        assert_eq!(back.seq, p.seq, "case {n}: seq");
        assert_eq!(back.bass.to_bits(), p.bass.to_bits(), "case {n}: bass");
        assert_eq!(back.kick.to_bits(), p.kick.to_bits(), "case {n}: kick");
        assert_eq!(back.onset.to_bits(), p.onset.to_bits(), "case {n}: onset");
        assert_eq!(back.snare.to_bits(), p.snare.to_bits(), "case {n}: snare");
    }
    // Rejections: wrong length, wrong magic.
    assert!(BeatPacket::parse(&[0u8; 23]).is_none(), "short packet accepted");
    let mut bad = cases[0].to_bytes();
    bad[0] = 0xFF;
    assert!(BeatPacket::parse(&bad).is_none(), "bad magic accepted");
    // Idle packet must read as not-capturing with all-zero values.
    let zero = BeatPacket::parse(&ZERO_PACKET.to_bytes()).unwrap();
    assert!(!zero.still_capturing() && zero.bass == 0.0 && zero.snare == 0.0);

    println!("selftest OK: {} round-trip cases, rejections, idle packet", cases.len());
    exit(0)
}

fn main() {
    let args = parse_args();
    if args.selftest {
        run_selftest();
    }
    if args.esp.is_none() && !args.stdout && args.tcp_port.is_none() {
        eprintln!("nothing to do: pass --esp <ip:port>, --stdout, and/or --tcp <port> (see --help)");
        exit(2);
    }

    // TCP JSON-line server (optional): one thread per client, lines broadcast from the
    // main loop through a shared std-only channel is overkill — instead each client thread
    // reads from a Mutex<Vec<String>> ring... simpler: clients get packets via a std
    // mpsc fan-out would clone receivers; use a shared latest-packet slot instead so late
    // joiners immediately see current state, then stream live updates.
    let latest: std::sync::Arc<std::sync::Mutex<Option<BeatPacket>>> =
        std::sync::Arc::new(std::sync::Mutex::new(None));
    if let Some(port) = args.tcp_port {
        let latest = latest.clone();
        thread::spawn(move || {
            let listener = match TcpListener::bind(format!("0.0.0.0:{port}")) {
                Ok(l) => l,
                Err(e) => {
                    eprintln!("tcp bind :{port} failed: {e}");
                    return;
                }
            };
            eprintln!("beatbridge: tcp json lines on :{port}");
            for stream in listener.incoming() {
                let Ok(mut stream) = stream else { continue };
                let latest = latest.clone();
                thread::spawn(move || {
                    let mut sent_seq: Option<u32> = None;
                    loop {
                        let pkt = {
                            let guard = latest.lock().unwrap();
                            *guard
                        };
                        if let Some(p) = pkt {
                            if sent_seq != Some(p.seq) {
                                sent_seq = Some(p.seq);
                                if writeln!(stream, "{}", p.json_line()).is_err() {
                                    break;
                                }
                            }
                        }
                        thread::sleep(Duration::from_millis(10));
                    }
                    let _ = stream.shutdown(Shutdown::Both);
                });
            }
        });
    }

    let socket = UdpSocket::bind(format!("0.0.0.0:{}", args.listen_port))
        .unwrap_or_else(|e| {
            eprintln!("bind :{} failed: {e}", args.listen_port);
            exit(1);
        });
    socket
        .set_read_timeout(Some(READ_TIMEOUT_SLICE))
        .expect("set_read_timeout");
    eprintln!(
        "beatbridge listening on udp :{} (esp={:?} stdout={} tcp={:?})",
        args.listen_port, args.esp, args.stdout, args.tcp_port
    );

    let send_socket = UdpSocket::bind("0.0.0.0:0").expect("bind sender socket");
    let mut buf = [0u8; 64];
    let mut last_rx = Instant::now();
    let mut idle_sent = false;
    let mut stdout_lock = std::io::stdout().lock();

    loop {
        match socket.recv_from(&mut buf) {
            Ok((n, _src)) => {
                let Some(pkt) = BeatPacket::parse(&buf[..n]) else {
                    continue; // malformed datagram: drop silently
                };
                last_rx = Instant::now();
                idle_sent = false;
                if let Some(esp) = &args.esp {
                    let _ = send_socket.send_to(&pkt.to_bytes(), esp);
                }
                if args.stdout {
                    let _ = writeln!(stdout_lock, "{}", pkt.stdout_line());
                    let _ = stdout_lock.flush();
                }
                if args.tcp_port.is_some() {
                    *latest.lock().unwrap() = Some(pkt);
                }
            }
            Err(e) if e.kind() == std::io::ErrorKind::WouldBlock || e.kind() == std::io::ErrorKind::TimedOut => {
                if !idle_sent && last_rx.elapsed() > IDLE_TIMEOUT {
                    // Fade-to-idle: one zero packet, then stay quiet until packets resume.
                    idle_sent = true;
                    if let Some(esp) = &args.esp {
                        let _ = send_socket.send_to(&ZERO_PACKET.to_bytes(), esp);
                    }
                    if args.stdout {
                        let _ = writeln!(stdout_lock, "{}", ZERO_PACKET.stdout_line());
                        let _ = stdout_lock.flush();
                    }
                    if args.tcp_port.is_some() {
                        *latest.lock().unwrap() = Some(ZERO_PACKET);
                    }
                }
            }
            Err(_) => {
                thread::sleep(Duration::from_millis(10));
            }
        }
    }
}
