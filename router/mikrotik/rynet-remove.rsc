{
:if ([:len [/interface/veth/find where name="veth-rynet" and comment="ryNet"]] = 0) do={:error "ryNet: nothing here was set up by rynet.rsc"}
/tool/netwatch/remove [find comment~"^ryNet"]
/ip/firewall/mangle/remove [find comment~"^ryNet"]
/ip/firewall/nat/remove [find comment~"^ryNet"]
/ip/dhcp-server/lease/remove [find comment~"^ryNet"]
/ip/address/remove [find comment~"^ryNet"]
/ip/route/remove [find comment="ryNet"]
/routing/table/remove [find comment="ryNet"]
/ip/firewall/address-list/remove [find list="rynet-direct" and comment="ryNet"]
:foreach r in=[/ip/firewall/filter/find where comment~"\\[ryNet: only unmarked\\]"] do={
  :local c [/ip/firewall/filter/get $r comment]
  /ip/firewall/filter/set $r comment=[:pick $c 0 [:find $c " [ryNet"]]
  /ip/firewall/filter/unset $r connection-mark
}
:foreach c in=[/container/find where comment="ryNet"] do={
  :do {/container/stop $c} on-error={}
  :local n 0
  :while (([:len [/container/find where .id=$c and stopped=yes]] = 0) and ($n < 30)) do={:delay 1s; :set n ($n + 1)}
  /container/remove $c
}
:delay 2s
/container/mounts/remove [find list="rynet" and comment="ryNet"]
/container/envs/remove [find list="rynet" and comment="ryNet"]
/interface/veth/remove [find name="veth-rynet" and comment="ryNet"]
:put "ryNet: removed, the LAN goes directly"
}
