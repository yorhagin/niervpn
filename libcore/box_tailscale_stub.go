//go:build !with_tailscale

package libcore

import "github.com/sagernet/sing-box/adapter/endpoint"

func registerTailscaleEndpoint(registry *endpoint.Registry) {
}
