package libcore

import (
	"context"
	"encoding/json"
	"fmt"
	"libcore/procfs"
	"log"
	"net"
	"net/netip"
	"strings"
	"syscall"

	"github.com/matsuridayo/libneko/neko_log"
	"github.com/sagernet/sing-box/adapter"
	"github.com/sagernet/sing-box/common/process"
	"github.com/sagernet/sing-box/experimental/libbox/platform"
	sblog "github.com/sagernet/sing-box/log"
	"github.com/sagernet/sing-box/option"
	tun "github.com/sagernet/sing-tun"
	"github.com/sagernet/sing/common/control"
	E "github.com/sagernet/sing/common/exceptions"
	"github.com/sagernet/sing/common/logger"
	N "github.com/sagernet/sing/common/network"
)

var boxPlatformInterfaceInstance platform.Interface = &boxPlatformInterfaceWrapper{}

type boxPlatformInterfaceWrapper struct{}

func (w *boxPlatformInterfaceWrapper) ReadWIFIState() adapter.WIFIState {
	state := strings.Split(intfBox.WIFIState(), ",")
	return adapter.WIFIState{
		SSID:  state[0],
		BSSID: state[1],
	}
}

func (w *boxPlatformInterfaceWrapper) Initialize(n adapter.NetworkManager) error {
	return nil
}

func (w *boxPlatformInterfaceWrapper) UsePlatformAutoDetectInterfaceControl() bool {
	return true
}

func (w *boxPlatformInterfaceWrapper) AutoDetectInterfaceControl(fd int) error {
	// call protect_path
	if !isBgProcess {
		_ = sendFdToProtect(fd, "protect_path")
		return nil
	}
	// bg process call VPNService
	return intfBox.AutoDetectInterfaceControl(int32(fd))
}

func (w *boxPlatformInterfaceWrapper) OpenTun(options *tun.Options, platformOptions option.TunPlatformOptions) (tun.Tun, error) {
	if len(options.IncludeUID) > 0 || len(options.ExcludeUID) > 0 {
		return nil, E.New("android: unsupported uid options")
	}
	if len(options.IncludeAndroidUser) > 0 {
		return nil, E.New("android: unsupported android_user option")
	}
	a, _ := json.Marshal(options)
	b, _ := json.Marshal(platformOptions)
	tunFd, err := intfBox.OpenTun(string(a), string(b))
	if err != nil {
		return nil, fmt.Errorf("intfBox.OpenTun: %v", err)
	}
	// Do you want to close it?
	tunFd, err = syscall.Dup(tunFd)
	if err != nil {
		return nil, fmt.Errorf("syscall.Dup: %v", err)
	}
	//
	options.FileDescriptor = int(tunFd)
	return tun.New(*options)
}

func (w *boxPlatformInterfaceWrapper) CloseTun() error {
	return nil
}

func (w *boxPlatformInterfaceWrapper) UsePlatformDefaultInterfaceMonitor() bool {
	return true
}

func (w *boxPlatformInterfaceWrapper) CreateDefaultInterfaceMonitor(l logger.Logger) tun.DefaultInterfaceMonitor {
	return &interfaceMonitorStub{}
}

func (w *boxPlatformInterfaceWrapper) UsePlatformInterfaceGetter() bool {
	return true
}

type androidInterfaceJSON struct {
	Index     int      `json:"index"`
	MTU       int      `json:"mtu"`
	Name      string   `json:"name"`
	Flags     int      `json:"flags"`
	Addresses []string `json:"addresses"`
	DNS       []string `json:"dns"`
	IsDefault bool     `json:"isDefault"`
}

func mapAndroidInterfaceFlags(mask int) net.Flags {
	var f net.Flags
	if mask&1 != 0 {
		f |= net.FlagUp
	}
	if mask&2 != 0 {
		f |= net.FlagBroadcast
	}
	if mask&4 != 0 {
		f |= net.FlagLoopback
	}
	if mask&8 != 0 {
		f |= net.FlagPointToPoint
	}
	if mask&16 != 0 {
		f |= net.FlagMulticast
	}
	if mask&32 != 0 {
		f |= net.FlagRunning
	}
	return f
}

func readAndroidInterfaces() ([]adapter.NetworkInterface, *control.Interface, error) {
	if intfBox == nil {
		return nil, nil, nil
	}
	raw := intfBox.NetworkInterfaces()
	if raw == "" {
		return nil, nil, nil
	}
	var items []androidInterfaceJSON
	if err := json.Unmarshal([]byte(raw), &items); err != nil {
		return nil, nil, err
	}
	ifaces := make([]adapter.NetworkInterface, 0, len(items))
	var defaultIface *control.Interface
	var fallbackIface *control.Interface
	for _, item := range items {
		addrs := make([]netip.Prefix, 0, len(item.Addresses))
		for _, cidr := range item.Addresses {
			prefix, err := netip.ParsePrefix(cidr)
			if err == nil {
				addrs = append(addrs, prefix)
			}
		}
		flags := mapAndroidInterfaceFlags(item.Flags)
		ctrl := control.Interface{
			Index:     item.Index,
			MTU:       item.MTU,
			Name:      item.Name,
			Flags:     flags,
			Addresses: addrs,
		}
		ifaces = append(ifaces, adapter.NetworkInterface{
			Interface:  ctrl,
			DNSServers: item.DNS,
		})
		if item.IsDefault && defaultIface == nil {
			ctrlCopy := ctrl
			defaultIface = &ctrlCopy
		}
		if fallbackIface == nil && flags&net.FlagUp != 0 && flags&net.FlagLoopback == 0 && len(addrs) > 0 {
			ctrlCopy := ctrl
			fallbackIface = &ctrlCopy
		}
	}
	if defaultIface == nil {
		defaultIface = fallbackIface
	}
	return ifaces, defaultIface, nil
}

func (w *boxPlatformInterfaceWrapper) Interfaces() ([]adapter.NetworkInterface, error) {
	ifaces, _, err := readAndroidInterfaces()
	return ifaces, err
}

func (w *boxPlatformInterfaceWrapper) IncludeAllNetworks() bool {
	return false
}

func (w *boxPlatformInterfaceWrapper) SendNotification(notification *platform.Notification) error {
	return nil
}

func (s *boxPlatformInterfaceWrapper) SystemCertificates() []string {
	return nil
}

// Android not using

func (w *boxPlatformInterfaceWrapper) UnderNetworkExtension() bool {
	return false
}

func (w *boxPlatformInterfaceWrapper) ClearDNSCache() {
}

// process.Searcher

func (w *boxPlatformInterfaceWrapper) FindProcessInfo(ctx context.Context, network string, source netip.AddrPort, destination netip.AddrPort) (*process.Info, error) {
	var uid int32
	if useProcfs {
		uid = procfs.ResolveSocketByProcSearch(network, source, destination)
		if uid == -1 {
			return nil, E.New("procfs: not found")
		}
	} else {
		var ipProtocol int32
		switch N.NetworkName(network) {
		case N.NetworkTCP:
			ipProtocol = syscall.IPPROTO_TCP
		case N.NetworkUDP:
			ipProtocol = syscall.IPPROTO_UDP
		default:
			return nil, E.New("unknown network: ", network)
		}
		var err error
		uid, err = intfBox.FindConnectionOwner(ipProtocol, source.Addr().String(), int32(source.Port()), destination.Addr().String(), int32(destination.Port()))
		if err != nil {
			return nil, err
		}
	}
	packageName, _ := intfBox.PackageNameByUid(uid)
	return &process.Info{UserId: uid, PackageName: packageName}, nil
}

// io.Writer

var disableSingBoxLog = false

func (w *boxPlatformInterfaceWrapper) Write(p []byte) (n int, err error) {
	// use neko_log
	if !disableSingBoxLog {
		log.Print(string(p))
	}
	return len(p), nil
}

// 日志

type boxPlatformLogWriterWrapper struct {
}

var boxPlatformLogWriter sblog.PlatformWriter = &boxPlatformLogWriterWrapper{}

func (w *boxPlatformLogWriterWrapper) DisableColors() bool { return true }

func (w *boxPlatformLogWriterWrapper) WriteMessage(level uint8, message string) {
	if !strings.HasSuffix(message, "\n") {
		message += "\n"
	}
	neko_log.LogWriter.Write([]byte(message))
}
