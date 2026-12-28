{
:local ver [/system/resource/get version]
:local dot [:find $ver "."]
:local minor [:pick $ver ($dot + 1) [:len $ver]]
:foreach c in={"."; " "; "b"; "r"} do={:local e [:find $minor $c]; :if ([:typeof $e] = "num") do={:set minor [:pick $minor 0 $e]}}
:if (([:tonum [:pick $ver 0 $dot]] < 7) or (([:tonum [:pick $ver 0 $dot]] = 7) and ([:tonum $minor] < 24))) do={:error "ryNet: RouterOS 7.24 or newer is needed, this is $ver"}
:local arch [/system/resource/get architecture-name]
:if (($arch != "arm64") and ($arch != "x86_64") and ($arch != "x86")) do={:error "ryNet: no build for $arch, only for arm64 and x86"}
:if ([:len [/system/package/find where name="container" and disabled=no]] = 0) do={:error "ryNet: install the container package (System - Packages) and reboot"}
:if (![/system/device-mode/get container]) do={:error "ryNet: allow containers: /system/device-mode/update container=yes fetch=yes, then press the button on the router or unplug it when asked"}
}

{
:global rynetPassword; :global rynetAddress; :global rynetLan; :global rynetDisk
:local arch "arm64"
:if ([/system/resource/get architecture-name] != "arm64") do={:set arch "x86_64"}
:local update ([:len [/container/find where name="rynet" and comment="ryNet"]] > 0)
:if (!$update and (([:len [/container/find where name="rynet"]] > 0) or ([:len [/interface/veth/find where name="veth-rynet"]] > 0))) do={:error "ryNet: a container or an interface named rynet is already here and was set up by hand, nothing is changed"}
:if (([:len $rynetPassword] > 0) and ([:len $rynetPassword] < 8)) do={:error "ryNet: rynetPassword is shorter than 8 characters"}

:local disk ""; :local room [/system/resource/get free-hdd-space]
:if ([:len $rynetDisk] > 0) do={
  :local d [/disk/find where mount-point=$rynetDisk]
  :if ([:len $d] = 0) do={:error "ryNet: there is no disk $rynetDisk, see /disk/print"}
  :set disk $rynetDisk; :set room [/disk/get $d free]
} else={
  :foreach d in=[/disk/find where mount-point!=""] do={
    :local f [/disk/get $d free]
    :if (([:typeof $f] = "num") and ($f > $room) and ([/disk/get $d fs]~"ext4|btrfs|xfs")) do={:set disk [/disk/get $d mount-point]; :set room $f}
  }
}
:if ($update) do={:set disk [/container/get [find name="rynet"] root-dir]; :if ([:pick $disk 0 1] = "/") do={:set disk [:pick $disk 1 [:len $disk]]}; :set disk [:pick $disk 0 [:find $disk "rynet/root"]]; :if ([:len $disk] > 0) do={:set disk [:pick $disk 0 ([:len $disk] - 1)]}}
:local dir "rynet"
:if ([:len $disk] > 0) do={:set dir "$disk/rynet"}
:if ($room < 45000000) do={:error "ryNet: 45 MB of free space is needed, connect a USB drive and format it as ext4"}

:local image ""
:foreach p in={"rynet-$arch.tar"; "$disk/rynet-$arch.tar"} do={:if ([:len [/file/find where name=$p]] > 0) do={:set image $p}}
:if ([:len $image] = 0) do={
  :if (![/system/device-mode/get fetch]) do={:error "ryNet: put rynet-$arch.tar from https://rynet.app/docs/router/ into Files, or allow downloads: /system/device-mode/update fetch=yes"}
  :set image "$dir-$arch.tar"
  :put "ryNet: downloading"
  /tool/fetch url="https://dl.rynet.app/router/$arch/latest.tar" dst-path=$image check-certificate=yes http-max-redirect-count=5
}

:local ready do={
  :local n 0
  :while (([:len [/container/find where name=$1 and stopped=yes]] = 0) and ($n < 90)) do={:delay 2s; :set n ($n + 1)}
  :return ([:len [/container/find where name=$1 and stopped=yes]] > 0)
}
:local answers do={
  :local n 0; :local ok false
  :while (!$ok and ($n < 60)) do={:delay 3s; :set n ($n + 1); :if ([/tool/netwatch/get [find name="rynet"] status] = "up") do={:set ok true}}
  :return $ok
}
:local limits do={
  :local high 200; :local max 256
  :if ([/system/resource/get total-memory] < 700000000) do={:set high 128; :set max 176}
  /container/set $1 memory-high=($high . "MiB") memory-max=($max . "MiB")
}

:if ($update) do={
  :local n 1
  :while ([/container/get [find name="rynet"] root-dir]~("root-" . $n . "\$")) do={:set n ($n + 1)}
  :if ([:len $rynetAddress] > 0) do={:put "ryNet: the panel address stays the same, only a new install changes it"}
  :if ([:len $rynetPassword] > 0) do={
    /container/envs/remove [find list="rynet" and key="RYNET_PASSWORD" and comment="ryNet"]
    /container/envs/add list=rynet key=RYNET_PASSWORD value=$rynetPassword comment="ryNet"
  }
  :put "ryNet: unpacking the new version, the old one is still working"
  /container/add file=$image name="rynet-new" interface=veth-rynet root-dir="$dir/root-$n" mountlists=rynet envlists=rynet logging=yes start-on-boot=no comment="ryNet"
  $limits [/container/find where name="rynet-new"]
  :if (![$ready "rynet-new"]) do={/container/remove [find name="rynet-new"]; :error "ryNet: the image did not unpack, the old version is still working"}
  :delay 20s
  /container/stop [find name="rynet"]; $ready "rynet"
  /container/set [find name="rynet"] name="rynet-old" start-on-boot=no restart-policy=no
  /container/set [find name="rynet-new"] name="rynet" start-on-boot=yes restart-policy=always restart-interval=30s
  /container/start [find name="rynet"]
  :delay 15s
  :if ([$answers]) do={
    /container/remove [find name="rynet-old"]
    :do {/file/remove $image} on-error={}
    :put "ryNet: updated"
  } else={
    /container/stop [find name="rynet"]; $ready "rynet"
    /container/remove [find name="rynet"]
    /container/set [find name="rynet-old"] name="rynet" start-on-boot=yes restart-policy=always restart-interval=30s
    /container/start [find name="rynet"]
    :error "ryNet: the new version did not answer, the old one is back"
  }
} else={
  :local lan $rynetLan
  :if ([:len $lan] = 0) do={:foreach s in=[/ip/dhcp-server/find where disabled=no] do={:if ([:len $lan] = 0) do={:set lan [/ip/dhcp-server/get $s interface]}}}
  :if ([:len $lan] = 0) do={:error "ryNet: which interface is the LAN? :global rynetLan \"bridge\", then import again"}
  :local bits 0; :local own; :local net
  :foreach i in=[/ip/address/find where interface=$lan and disabled=no] do={
    :local a [/ip/address/get $i address]; :local b [:tonum [:pick $a ([:find $a "/"] + 1) [:len $a]]]
    :if (($bits = 0) and ($b >= 8) and ($b <= 29)) do={:set bits $b; :set own [:toip [:pick $a 0 [:find $a "/"]]]}
  }
  :if ($bits = 0) do={:error "ryNet: $lan has no IPv4 address"}
  :local mask (255.255.255.255 << (32 - $bits)); :set net ($own & $mask); :local size (1 << (32 - $bits))

  :local free do={
    :if ([:len [/ip/address/find where address~("^" . $1 . "/")]] > 0) do={:return false}
    :foreach l in=[/ip/dhcp-server/lease/find where address=$1] do={:if (($3 = "strict") or ![/ip/dhcp-server/lease/get $l dynamic] or ([/ip/dhcp-server/lease/get $l status] = "bound")) do={:return false}}
    :foreach a in=[/ip/arp/find where address=$1] do={:if ([/ip/arp/get $a complete] or (($3 = "strict") and ([:len [/ip/arp/get $a mac-address]] > 0))) do={:return false}}
    :foreach r in=[/ping $1 count=2 interval=200ms interface=$2 as-value] do={:if (($r->"status") != "timeout") do={:return false}}
    :return true
  }
  :local panel
  :if ([:len $rynetAddress] > 0) do={
    :set panel [:toip $rynetAddress]
    :if ([:typeof $panel] != "ip") do={:error "ryNet: $rynetAddress is not an address"}
    :if (($panel & $mask) != $net) do={:error "ryNet: $panel is outside of the LAN $net/$bits"}
    :if (![$free $panel $lan]) do={:error "ryNet: $panel is already in use"}
  } else={
    :local found false
    :foreach how in={"strict"; "loose"} do={
      :local at 10; :if ($size <= 12) do={:set at 2}
      :while (!$found and ($at < ($size - 1)) and ($at < 255)) do={
        :set panel ($net + $at); :set at ($at + 1)
        :if ([$free $panel $lan $how]) do={:set found true}
      }
    }
    :if (!$found) do={:error "ryNet: no free address was found, choose one: :global rynetAddress \"...\", then import again"}
  }

  :local inside; :local k 0
  :foreach c in={172.18.0.0; 172.19.0.0; 172.20.0.0; 172.28.0.0; 172.31.255.0; 10.254.254.0; 10.177.77.0; 192.168.254.0} do={
    :if ($k = 0) do={
      :local busy false
      :foreach r in=[/ip/route/find where dst-address!=0.0.0.0/0] do={
        :local d [:tostr [/ip/route/get $r dst-address]]; :local s [:find $d "/"]
        :if ([:typeof $s] = "num") do={
          :local b [:tonum [:pick $d ($s + 1) [:len $d]]]; :if ($b > 24) do={:set b 24}
          :local m (255.255.255.255 << (32 - $b))
          :if (([:toip [:pick $d 0 $s]] & $m) = ($c & $m)) do={:set busy true}
        }
      }
      :if (!$busy) do={:set inside $c; :set k 1}
    }
  }
  :if ($k = 0) do={:error "ryNet: no free network for the container"}
  :local gate ($inside + 1); :local box ($inside + 2)

  :put "ryNet: LAN $lan $net/$bits, panel $panel, container $box, files in $dir"
  :do {
    /interface/veth/add name=veth-rynet address="$box/30" gateway=$gate comment="ryNet"
    /ip/address/add address="$gate/30" interface=veth-rynet comment="ryNet"
    /container/mounts/add list=rynet src="/$dir/data" dst=/data comment="ryNet"
    /container/envs/add list=rynet key=HOME value=/tmp comment="ryNet"
    :if ([:len $rynetPassword] > 0) do={/container/envs/add list=rynet key=RYNET_PASSWORD value=$rynetPassword comment="ryNet"}
    :put "ryNet: unpacking"
    /container/add file=$image name=rynet interface=veth-rynet root-dir="$dir/root-1" mountlists=rynet envlists=rynet logging=yes start-on-boot=yes restart-policy=always restart-interval=30s comment="ryNet"
    $limits [/container/find where name="rynet"]
    :if (![$ready "rynet"]) do={:error "the image did not unpack"}

    /routing/table/add name=rynet fib comment="ryNet"
    /ip/route/add dst-address=0.0.0.0/0 gateway=$box routing-table=rynet comment="ryNet"
    :foreach a in={"0.0.0.0/8"; "10.0.0.0/8"; "100.64.0.0/10"; "127.0.0.0/8"; "169.254.0.0/16"; "172.16.0.0/12"; "192.168.0.0/16"; "224.0.0.0/4"; "240.0.0.0/4"} do={/ip/firewall/address-list/add list=rynet-direct address=$a comment="ryNet"}
    /ip/firewall/mangle/add chain=prerouting in-interface=$lan connection-state=new connection-mark=no-mark dst-address-type=!local dst-address-list=!rynet-direct action=mark-connection new-connection-mark=rynet passthrough=yes disabled=yes comment="ryNet LAN: new connections"
    /ip/firewall/mangle/add chain=prerouting in-interface=$lan connection-mark=rynet dst-address-list=!rynet-direct action=mark-routing new-routing-mark=rynet passthrough=no disabled=yes comment="ryNet LAN: to ryNet"
    :foreach p in={"udp"; "tcp"} do={/ip/firewall/nat/add chain=dstnat in-interface=$lan protocol=$p dst-port=53 action=dst-nat to-addresses=$box to-ports=53 disabled=yes comment="ryNet LAN: DNS $p"}
    /ip/firewall/nat/add chain=srcnat src-address="$inside/30" action=masquerade comment="ryNet: its own connections"

    /ip/address/add address="$panel/32" interface=$lan comment="ryNet: panel"
    /ip/firewall/nat/add chain=dstnat in-interface=$lan dst-address=$panel protocol=tcp dst-port=80 action=dst-nat to-addresses=$box to-ports=9090 comment="ryNet: panel"
    :foreach s in=[/ip/dhcp-server/find where interface=$lan] do={:do {/ip/dhcp-server/lease/add address=$panel mac-address=[/interface/veth/get [find name="veth-rynet"] mac-address] server=[/ip/dhcp-server/get $s name] comment="ryNet: panel address is taken"} on-error={}}

    :foreach r in=[/ip/firewall/filter/find where action=fasttrack-connection and dynamic=no] do={
      :if ([:len [/ip/firewall/filter/get $r connection-mark]] = 0) do={/ip/firewall/filter/set $r connection-mark=no-mark comment=([/ip/firewall/filter/get $r comment] . " [ryNet: only unmarked]")}
    }

    /container/start [find name="rynet"]
    /tool/netwatch/add name=rynet host=$box type=tcp-conn port=9090 interval=10s timeout=3s comment="ryNet: LAN goes directly while ryNet is off" up-script="/ip/firewall/mangle/enable [find comment~\"^ryNet LAN\"]; /ip/firewall/nat/enable [find comment~\"^ryNet LAN\"]; :log warning \"ryNet is on\"" down-script="/ip/firewall/mangle/disable [find comment~\"^ryNet LAN\"]; /ip/firewall/nat/disable [find comment~\"^ryNet LAN\"]; :log warning \"ryNet is off, the LAN goes directly\""
    :if (![$answers]) do={:error "it does not answer, see /log/print where topics~\"container\""}
    :do {/file/remove $image} on-error={}
    :put "ryNet: ready. Panel: http://$panel"
  } on-error={
    :put "ryNet: did not start, the LAN goes directly as before. Look at /log/print, then remove it with rynet-remove.rsc and try again"
    :error "ryNet: stopped"
  }
}
:set rynetPassword; :set rynetAddress; :set rynetLan; :set rynetDisk
}
