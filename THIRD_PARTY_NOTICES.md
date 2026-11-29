# Third-party notices and provenance

The root [MIT license](LICENSE) covers original Watch Sync code, documentation and
project artwork. It does not relicense third-party software, provider content,
service names or trademarks. No streaming video, provider application, Android SDK
binary or third-party Java library is bundled in this source tree or live APK.
The Java runtime uses Android/platform APIs; SDK packages are downloaded separately.

## Optional computer dependencies

`tools/requirements.txt` pins PyChromecast. Its dependencies are installed
separately in a local virtual environment, not packaged in the Android app.
Transitive versions can vary; retain the notices supplied with installed packages
when redistributing any of them.

| Package | License | Upstream |
| --- | --- | --- |
| PyChromecast | MIT | [source/license](https://github.com/home-assistant-libs/pychromecast/blob/master/LICENSE) |
| protobuf | BSD-3-Clause | [license](https://github.com/protocolbuffers/protobuf/blob/main/LICENSE) |
| zeroconf | LGPL-2.1-or-later | [source](https://github.com/python-zeroconf/python-zeroconf) |
| casttube | MIT | [source](https://github.com/ur1katz/casttube) |
| requests | Apache-2.0 | [license](https://github.com/psf/requests/blob/main/LICENSE) |
| urllib3 | MIT | [license](https://github.com/urllib3/urllib3/blob/main/LICENSE.txt) |
| charset-normalizer | MIT | [source](https://github.com/jawah/charset_normalizer) |
| idna | BSD-3-Clause | [license](https://github.com/kjd/idna/blob/master/LICENSE.md) |
| certifi | MPL-2.0 | [source](https://github.com/certifi/python-certifi) |

CI separately uses [GitHub Actions](https://github.com/actions),
[Android Emulator Runner](https://github.com/ReactiveCircus/android-emulator-runner),
[Gitleaks](https://github.com/gitleaks/gitleaks/blob/master/LICENSE) (MIT) and the
Android/JDK toolchains under their own licenses. Locally used
[actionlint](https://github.com/rhysd/actionlint/blob/main/LICENSE.txt) is MIT.
These tools are not redistributed in the application.

## Cast protocol references

The native bounded wire/authentication implementation references Google Open Screen's
[DeviceAuth verification](https://github.com/chromium/openscreen/blob/main/cast/sender/channel/cast_auth_util.cc)
and [Cast channel schema](https://github.com/chromium/openscreen/blob/main/cast/common/channel/proto/cast_channel.proto).
No Open Screen runtime or generated protobuf Java library is bundled. Its
BSD-3-Clause notice is retained below for protocol-derived material:

> Copyright 2018 The Chromium Authors
>
> Redistribution and use in source and binary forms, with or without
> modification, are permitted provided that the following conditions are met:
>
> * Redistributions of source code must retain the above copyright notice,
>   this list of conditions and the following disclaimer.
> * Redistributions in binary form must reproduce the above copyright notice,
>   this list of conditions and the following disclaimer in the documentation
>   and/or other materials provided with the distribution.
> * Neither the name of Google LLC nor the names of its contributors may be
>   used to endorse or promote products derived from this software without
>   specific prior written permission.
>
> THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
> AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
> IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
> ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR CONTRIBUTORS BE
> LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
> CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
> SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
> INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
> CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
> ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
> POSSIBILITY OF SUCH DAMAGE.

See the [upstream license](https://github.com/chromium/openscreen/blob/main/LICENSE).

## Fixtures and artwork

Android test assets are minimized synthetic/public catalog fragments for parsing,
identity and ordering regressions, not saved signed account pages. Public catalog
titles/IDs remain associated with their respective providers; their inclusion does
not grant rights to provider artwork, page layouts, descriptions or media. Add
only the minimum fields necessary to reproduce a parser failure. Prefer synthetic
values and retain provenance when a fixture includes reused material.

Cast authentication vectors are generated with synthetic keys and certificates;
private test keys are not retained. Original Watch Sync SVG/vector assets and the
banner are included under MIT. No font file is distributed; choose a suitably
licensed font when regenerating lettering. See [branding](android/branding/README.md).

The project is independent and unofficial. NVIDIA, Google, Trakt, Netflix, Apple,
Amazon, Plex, JioHotstar and Sony names/trademarks remain their owners'. The source
license grants no streaming subscription, provider API entitlement or endorsement.
