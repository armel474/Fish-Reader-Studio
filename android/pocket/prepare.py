"""Bundle pinned Kyutai inference modules without CLI, network or voice cloning."""
from pathlib import Path
import shutil
root=Path('upstream/rust/src')
for name in ['config','defaults','weights','rng','text','model','tokenizer']:
    src=(root/(name+'.rs')).read_text()
    if name=='config':
        src=src.replace('include!(concat!(env!("OUT_DIR"), "/embedded.rs"));','pub const CONFIGS: &[(&str,&str)] = &[];')
    if name=='model':
        i=src.index('        if defaults::is_predefined_voice(source)')
        j=src.index('    /// Encodes mono',i)
        src=src[:i]+'        bail!("Expected a packaged voice")\n    }\n\n'+src[j:]
    if name=='tokenizer':
        i=src.index('            log::info!("Loading sentencepiece')
        j=src.index('    pub fn encode',i)
        src=src[:i]+'            bail!("Expected JSON")\n        }\n    }\n\n'+src[j:]
        src='\n'.join(line for line in src.splitlines() if 'SentencePiece(' not in line)
    Path('src',name+'.rs').write_text('// Adapted from Kyutai Pocket TTS (MIT), offline French build.\n'+src)
