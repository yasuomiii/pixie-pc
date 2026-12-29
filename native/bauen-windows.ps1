# Baut den Rechenteil fuer KI-Modelle ohne Internet (llama.cpp, feste Version) als zwei DLLs:
# eine schnelle fuer Prozessoren mit AVX2 (fast alle seit 2013) und eine fuer aeltere.
$ErrorActionPreference = 'Stop'
$commit = '4ce0974e706b419540b3b3e94d08210963761654'
$here = $PSScriptRoot; $work = Join-Path $here 'work'; $src = Join-Path $work 'llama.cpp'
$out = Join-Path (Split-Path $here) 'resources-pc\windows-x64'
New-Item -ItemType Directory -Force $src, $out | Out-Null
if (-not (Test-Path (Join-Path $src '.git'))) {
  git -C $src init -q; git -C $src remote add origin https://github.com/ggml-org/llama.cpp
  git -C $src fetch -q --depth 1 origin $commit; git -C $src checkout -q FETCH_HEAD
}
if ((git -C $src rev-parse HEAD) -ne $commit) { throw 'Falsche llama.cpp-Version' }
$java = $env:JAVA_HOME -replace '\\', '/'
function One($name, $flags) {
  $b = Join-Path $work $name
  cmake -S $here -B $b -A x64 "-DLLAMA_SRC=$($src -replace '\\','/')" "-DOUT_NAME=$name" "-DJAVA_HOME=$java" -DGGML_NATIVE=OFF @flags
  if ($LASTEXITCODE) { throw "cmake $name" }
  cmake --build $b --config Release --target $name -j 4 -- /v:m /nologo
  if ($LASTEXITCODE) { throw "bauen $name" }
  Copy-Item (Get-ChildItem $b -Recurse -Filter "$name.dll")[0].FullName $out
}
One 'pixiellama_fast' @('-DGGML_AVX2=ON', '-DGGML_AVX=ON', '-DGGML_FMA=ON', '-DGGML_F16C=ON', '-DGGML_BMI2=ON')
One 'pixiellama' @('-DGGML_AVX2=OFF', '-DGGML_AVX=OFF', '-DGGML_FMA=OFF', '-DGGML_F16C=OFF', '-DGGML_BMI2=OFF', '-DGGML_SSE42=ON')
Get-ChildItem $out
