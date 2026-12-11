//go:build with_tailscale

package libcore

import (
	"context"
	"net/netip"
	"strings"
	"time"

	mDNS "github.com/miekg/dns"
	"github.com/sagernet/sing-box/adapter"
	"github.com/sagernet/sing-box/adapter/endpoint"
	C "github.com/sagernet/sing-box/constant"
	"github.com/sagernet/sing-box/dns"
	"github.com/sagernet/sing-box/log"
	"github.com/sagernet/sing-box/option"
	"github.com/sagernet/sing-box/protocol/tailscale"
	"github.com/sagernet/sing/service"
)

func registerTailscaleEndpoint(registry *endpoint.Registry) {
	tailscale.RegisterEndpoint(registry)
}

func registerTailscaleDNSTransport(registry *dns.TransportRegistry) {
	dns.RegisterTransport[option.TailscaleDNSServerOptions](registry, C.DNSTypeTailscale, newTailscalePeerDNSTransport)
}

func getTailscaleIP(em adapter.EndpointManager) string {
	if em == nil {
		return ""
	}
	for _, raw := range em.Endpoints() {
		ep, ok := raw.(*tailscale.Endpoint)
		if !ok || ep.Server() == nil {
			continue
		}
		addr4, _ := ep.Server().TailscaleIPs()
		if addr4.IsValid() {
			return addr4.String()
		}
	}
	return ""
}

type tailscalePeerDNSTransport struct {
	adapter.DNSTransport
	endpointTag     string
	endpointManager adapter.EndpointManager
	endpoint        *tailscale.Endpoint
}

func newTailscalePeerDNSTransport(
	ctx context.Context,
	logger log.ContextLogger,
	tag string,
	options option.TailscaleDNSServerOptions,
) (adapter.DNSTransport, error) {
	base, err := tailscale.NewDNSTransport(ctx, logger, tag, options)
	if err != nil {
		return nil, err
	}
	return &tailscalePeerDNSTransport{
		DNSTransport:    base,
		endpointTag:     options.Endpoint,
		endpointManager: service.FromContext[adapter.EndpointManager](ctx),
	}, nil
}

func (t *tailscalePeerDNSTransport) Start(stage adapter.StartStage) error {
	if err := t.DNSTransport.Start(stage); err != nil {
		return err
	}
	if stage == adapter.StartStateInitialize && t.endpointManager != nil {
		if raw, ok := t.endpointManager.Get(t.endpointTag); ok {
			if ep, ok := raw.(*tailscale.Endpoint); ok {
				t.endpoint = ep
			}
		}
	}
	return nil
}

func (t *tailscalePeerDNSTransport) Exchange(ctx context.Context, message *mDNS.Msg) (*mDNS.Msg, error) {
	resp, err := t.DNSTransport.Exchange(ctx, message)
	if err == nil && resp != nil && resp.Rcode == mDNS.RcodeSuccess && len(resp.Answer) > 0 {
		return resp, nil
	}

	if len(message.Question) == 1 && t.endpoint != nil {
		q := message.Question[0]
		if q.Qtype == mDNS.TypeA || q.Qtype == mDNS.TypeAAAA {
			queryName := strings.TrimSuffix(strings.ToLower(q.Name), ".")
			if srv := t.endpoint.Server(); srv != nil {
				if lc, lcErr := srv.LocalClient(); lcErr == nil && lc != nil {
					for attempt := 0; attempt < 16; attempt++ {
						if attempt > 0 {
							select {
							case <-ctx.Done():
								return resp, err
							case <-time.After(500 * time.Millisecond):
							}
						}
						status, stErr := lc.Status(ctx)
						if stErr != nil || status == nil {
							continue
						}

						var bestAddrs []netip.Addr
						bestScore := -1

						checkPeer := func(dnsName string, hostName string, ips []netip.Addr, online bool, exitNode bool, isSelf bool) {
							dnsFull := strings.TrimSuffix(strings.ToLower(strings.TrimSpace(dnsName)), ".")
							dnsShort := ""
							if dnsFull != "" {
								dnsShort = strings.SplitN(dnsFull, ".", 2)[0]
							}
							hostShort := strings.ToLower(strings.TrimSpace(hostName))
							matched := (dnsFull != "" && dnsFull == queryName) ||
								(dnsShort != "" && dnsShort == queryName) ||
								(hostShort != "" && hostShort == queryName)
							if !matched {
								return
							}

							var filtered []netip.Addr
							for _, addr := range ips {
								if q.Qtype == mDNS.TypeA && addr.Is4() {
									filtered = append(filtered, addr)
								} else if q.Qtype == mDNS.TypeAAAA && addr.Is6() {
									filtered = append(filtered, addr)
								}
							}
							if len(filtered) == 0 {
								return
							}

							score := 1
							if isSelf {
								score = 0
							}
							if online {
								score += 2
							}
							if exitNode {
								score += 4
							}
							if score > bestScore {
								bestScore = score
								bestAddrs = filtered
							}
						}

						for _, peer := range status.Peer {
							if peer != nil {
								checkPeer(peer.DNSName, peer.HostName, peer.TailscaleIPs, peer.Online, peer.ExitNodeOption, false)
							}
						}
						if status.Self != nil {
							checkPeer(status.Self.DNSName, status.Self.HostName, status.Self.TailscaleIPs, status.Self.Online, status.Self.ExitNodeOption, true)
						}

						if len(bestAddrs) > 0 {
							return dns.FixedResponse(message.Id, q, bestAddrs, C.DefaultDNSTTL), nil
						}
						if len(status.Peer) > 0 && attempt >= 3 {
							break
						}
					}
				}
			}
		}
	}

	return resp, err
}
