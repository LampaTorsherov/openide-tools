#!/usr/bin/env python3
"""Focused signature/registration audit of the exact SDK in CI; no application execution."""
import json
import pathlib
import re
import subprocess
import sys
import zipfile

ci = sys.argv[3:] == ['--ci']
root, dest = map(pathlib.Path, sys.argv[1:3])
dest.mkdir(parents=True, exist_ok=True)
info = json.loads((root / 'product-info.json').read_text(encoding='utf-8-sig'))
if info.get('buildNumber') != '263.7307.200.5' or info.get('productCode') != 'IC':
    raise SystemExit('Wrong SDK')
selected = re.compile(r'(?:^|/)(?:LspClient|LspClientManager|LspClientDescriptor|ProjectWideLspClientDescriptor|LspCustomization|LspDiagnosticsSupport|Lsp4jClient|LspServerNotificationsHandler|LspInheritanceMarkersSupport|LspCodeVisionProvider|LspCodeActionsSupport|LspFormattingSupport|LspInlayHintSupport|LspSemanticTokensSupport|CodeVisionProvider|CodeVisionGroupSettingProvider|ClickableTextCodeVisionEntry|DaemonBoundCodeVisionProvider|InlayModel|EditorCustomElementRenderer|ModuleManager|ModifiableModuleModel|ModuleType|ModuleBuilder|EmptyModuleType|SdkType|ProjectOpenProcessor(?:\$ProjectOpenOptions)?|ProjectUtilKt|PlatformProjectOpenProcessor|OpenProjectTask|SetupJavaProjectFromSourcesActivity|ExistingJdkConfigurationActivity|SdkPreIndexingRequiredForSmartModeActivity|JdkAuto|JdkAutoHintService|ProjectActivity|StartupActivity|ProjectRootManager|ProjectJdkTable|ConfigurationType|ConfigurationTypeBase|ConfigurationFactory|RunConfigurationBase|CommandLineState|ProcessHandlerFactory|SMTestRunnerConnectionUtil|SMTRunnerConsoleProperties|GeneralToSMTRunnerEventsConvertor|XDebuggerManager|XDebugProcess|XDebugSession|XLineBreakpointType|IDebugProtocolServer|DSPLauncher|EelApi|EelDescriptor|EelMachine|EelMachineResolver|EelEnvironmentInitializer|EelExecApi|EelProcess|EelTunnelsApi|IjentApi|IjentDeployer|IjentConnectionStrategy|IjentSessionProvider|IjentNioFileSystemProvider|IjentNioWatchService|TcpEelMachine|TcpEelDescriptor|TcpEelEnvironmentInitializer|SshEelConsts)\.class$')
# Only platform/JetBrains open API namespaces; exclude proprietary third-party plugin jars.
allowed = ('com/intellij/', 'org/eclipse/lsp4j/', 'org/jetbrains/plugins/terminal/')
markers = re.compile(r'ExistingJdkConfigurationActivity|SetupJavaProjectFromSourcesActivity|SdkPreIndexingRequiredForSmartModeActivity|JdkAutoHintService|codeVisionProvider|codeVisionGroupSettingProvider|eelMachineResolver|eelEnvironmentInitializer|ijentConnectionStrategy|ijentSessionProvider|projectOpenProcessor|moduleType|intellij\.platform\.(?:eel|ijent|lsp)|testRunner|xdebugger', re.I)
manifest = []
errors = []
startup = re.compile(r'(?:SetupJavaProjectFromSourcesActivity|ExistingJdkConfigurationActivity|SdkPreIndexingRequiredForSmartModeActivity|JdkAuto|JdkAutoHintService|PlatformProjectOpenProcessor|EmptyModuleType|EelMachineResolver|EelEnvironmentInitializer|TcpEelEnvironmentInitializer|IjentDeployer|IjentSessionProvider|IjentConnectionStrategy)$')
if ci:
    # Only for a failed build or a requested API review, never a product dependency.
    selected = re.compile(
        r'(?:^|/)(?:BeforeRunTask|BeforeRunTaskProvider|LaunchBrowserBeforeRunTask|RunManagerImpl|'
        r'RunConfigurationBeforeRunProvider|RunnerAndConfigurationSettingsImpl|CodeVisionState(?:\$Ready)?|'
        r'CodeVisionProvider|FileEditorManager|FileChooserDescriptor(?:Factory)?|ConfigurationException|'
        r'Disposer|SdkType|ProjectJdkTableImpl|ProjectOpenProcessor(?:\$ProjectOpenOptions)?|'
        r'OpenProjectTask(?:Kt|Builder|\$Builder)?|ProjectUtilKt|UIWizardUtil(?:Kt)?|ModuleBuilder|'
        r'LspClientManager(?:Impl|Listener)?|Lsp4jServerWrapperCreator|ActionManager(?:Impl)?)\.class$')
    startup = re.compile(r'.')
with (dest / 'registrations.txt').open('w', encoding='utf-8') as regs, (dest / 'signatures.txt').open('w', encoding='utf-8') as sig, (dest / 'lifecycle-bytecode.txt').open('w', encoding='utf-8') as life:
    for jar in sorted(root.rglob('*.jar')):
        rel = jar.relative_to(root).as_posix()
        if not (rel.startswith('lib/') or rel.startswith(('plugins/java/', 'plugins/platform-testRunner-plugin/', 'plugins/terminal/'))):
            continue
        try:
            with zipfile.ZipFile(jar) as z:
                names = z.namelist()
                classes = [n for n in names if n.startswith(allowed) and selected.search(n)]
                if classes:
                    names_java = [n[:-6].replace('/', '.') for n in classes]
                    manifest.extend({'jar': rel, 'class': n} for n in names_java)
                    sig.write(f'\n=== {rel} ===\n'); sig.flush()
                    proc = subprocess.run(['javap', '-p', '-classpath', str(jar), *names_java], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, timeout=90)
                    sig.write(proc.stdout)
                    if proc.returncode: errors.append(f'{rel}: javap {proc.returncode}')
                    focused = [n for n in names_java if startup.search(n)]
                    if focused:
                        life.write(f'\n=== {rel} ===\n'); life.flush()
                        proc = subprocess.run(['javap', '-p', '-c', *(['-v'] if ci else []), '-classpath', str(jar), *focused], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, timeout=90)
                        life.write(proc.stdout)
                        if proc.returncode: errors.append(f'{rel}: lifecycle javap {proc.returncode}')
                if ci: continue
                for name in names:
                    if not name.endswith('.xml') or ('META-INF/' not in name and not name.startswith('intellij.')): continue
                    if z.getinfo(name).file_size > 4_000_000: continue
                    xml = z.read(name).decode('utf-8', 'replace')
                    hits = list(markers.finditer(xml))
                    if hits:
                        regs.write(f'\n=== {rel}!{name} ===\n')
                        spans = []
                        for m in hits[:150]:
                            a,b=max(0,m.start()-220),min(len(xml),m.end()+300)
                            if spans and a <= spans[-1][1]: spans[-1]=(spans[-1][0],max(b,spans[-1][1]))
                            else: spans.append((a,b))
                        for a,b in spans: regs.write(xml[a:b]+'\n---\n')
        except (OSError, zipfile.BadZipFile, subprocess.TimeoutExpired) as e:
            errors.append(f'{rel}: {type(e).__name__}')
(dest / 'manifest.json').write_text(json.dumps({'build':info['buildNumber'], 'classes':manifest, 'errors':errors},indent=2),encoding='utf-8')
print(f'Audited {len(manifest)} classes; {len(errors)} scan errors. Presence is not support/runtime proof.')
if ci and (errors or not manifest):
    raise SystemExit('Incomplete targeted SDK audit')
