// Public metadata only. No account, device registration or credentials.
use isideload::{anisette::{AnisetteProvider,remote_v3::RemoteV3AnisetteProvider},auth::grandslam::GrandSlam};
#[tokio::main(worker_threads=2)]
async fn main() {
    let _=rustls::crypto::ring::default_provider().install_default();
    let service=RemoteV3AnisetteProvider::default_provider().unwrap();
    let info=service.get_client_info().await.unwrap();
    println!("Apple lookup: {:?}",GrandSlam::new(info,false,None).await.map(|_|()));
    println!("Anisette client info: {:?}",service.set_client_info_override(None).get_client_info().await.map(|_|()));
}
