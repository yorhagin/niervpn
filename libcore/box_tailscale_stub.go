//go:build !with_tailscale

package libcore

import (
	"github.com/sagernet/sing-box/adapter"
	"github.com/sagernet/sing-box/adapter/endpoint"
	"github.com/sagernet/sing-box/dns"
)

func registerTailscaleEndpoint(registry *endpoint.Registry) {
}

func registerTailscaleDNSTransport(registry *dns.TransportRegistry) {
}

func getTailscaleIP(em adapter.EndpointManager) string {
	return ""
}
