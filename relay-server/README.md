# Nier VPS Reverse Relay

Lightweight zero-dependency reverse tunnel relay so a **Host a Node** device behind Wi-Fi NAT or 4G/5G CGNAT can share its connection with a **Connect to a Peer** device in another country through your own VPS.

## 1. Run on your VPS

Using Go:

```bash
go run main.go -control :7443 -token YOUR_SECRET_TOKEN
```

Or build a static binary:

```bash
go build -ldflags="-s -w" -o nier-relay main.go
./nier-relay -control :7443 -token YOUR_SECRET_TOKEN
```

Or with Docker:

```bash
docker build -t nier-relay .
docker run -d --name nier-relay --restart unless-stopped \
  --network host \
  nier-relay -control :7443 -token YOUR_SECRET_TOKEN
```

Optional TLS flags (`-cert fullchain.pem -key privkey.pem`) wrap the control & data tunnel in TLS when **Use TLS for Relay Tunnel** is enabled in Nier VPN.

Make sure your VPS firewall allows the control port (`7443`) and the chosen client port (e.g. `10808`).

## 2. Host a Node (Country A)

1. Open **Profiles → + → Host a Node**
2. Set **Node Protocol** to **Nier VPS Reverse Relay**
3. Enter your VPS IP/domain in **Relay Server**, Control Port `7443`, Client Port `10808`, and your **Relay Token** (plus optional SOCKS5/HTTP username & password)
4. Tap **Apply**, select the host profile, and tap **Host** on Home.

## 3. Connect to a Peer (Country B)

- Tap **Client QR** or **Copy Client Link / Config** in the Host profile's share/edit screen, and import it into **Connect to a Peer** (`socks5://[user:pass@]YOUR_VPS:10808`).
