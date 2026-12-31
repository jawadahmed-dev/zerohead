Name: zerohead
Version: %{version_number}
Release: 1
Summary: Your team of AI agents
License: MIT
Requires: git, alsa-lib, libX11, libXext, libXi, libXrender, libXtst, libXrandr, libglvnd-glx, fontconfig
Recommends: webkit2gtk4.1
AutoReqProv: no
%global __os_install_post %{nil}
%global _binary_payload w6.xzdio
%description
Run a team of AI agents on your computer.
%install
mkdir -p %{buildroot}
cp -a %{payload}/. %{buildroot}/
%files
/opt/zerohead
/usr/bin/zerohead-desktop
/usr/share/applications/zerohead.desktop
/usr/share/pixmaps/zerohead.png
