mod config;
mod defaults;
mod model;
mod rng;
mod text;
mod tokenizer;
mod weights;
mod download {
    pub fn download_if_necessary(source:&str)->anyhow::Result<std::path::PathBuf>{
        let path=std::path::PathBuf::from(source);
        anyhow::ensure!(path.is_absolute() && path.is_file(),"Missing local model asset");
        Ok(path)
    }
}
use std::{cell::RefCell, sync::atomic::{AtomicBool,Ordering}};
use jni::{JNIEnv,objects::{JClass,JString},sys::jfloatArray};
type Backend=xn::Unquantized<f32,xn::CpuDevice>;
type Reader=model::TtsModel<Backend>;
thread_local! {static READER: RefCell<Option<Reader>>=const {RefCell::new(None)};}
static STOP:AtomicBool=AtomicBool::new(false);

pub fn generate(dir:&str,voice:&str,text:&str)->anyhow::Result<Vec<f32>>{
    anyhow::ensure!(matches!(voice,"estelle"|"paul"));
    READER.with(|slot|{
        let mut state=slot.borrow_mut();
        if state.is_none(){
            let yaml=std::fs::read_to_string(format!("{dir}/french.yaml"))?.replace("@DIR@",dir);
            let cfg=config::Config::parse(&yaml)?;
            *state=Some(Reader::load(cfg,config::Origin::Custom("french.yaml".into()),&Default::default())?);
        }
        let m=state.as_ref().unwrap();
        let style=m.get_state_for_audio_prompt(&format!("{dir}/{voice}.safetensors"),false)?;
        let mut result=Vec::new();
        m.generate_audio_stream(&style,text,50,None,&STOP,&mut |part|{
            anyhow::ensure!(result.len()<24000*100);
            result.extend_from_slice(part);
            Ok(())
        })?;
        anyhow::ensure!(!result.is_empty() && result.iter().all(|x|x.is_finite()));
        Ok(result)
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_app_fishreadv2_Pocket_clear(_:JNIEnv,_:JClass){
    READER.with(|slot|*slot.borrow_mut()=None);
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_app_fishreadv2_Pocket_cancel(_:JNIEnv,_:JClass){
    STOP.store(true,Ordering::Relaxed);
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_app_fishreadv2_Pocket_say(mut env:JNIEnv,_:JClass,d:JString,v:JString,t:JString)->jfloatArray{
    let run=std::panic::catch_unwind(std::panic::AssertUnwindSafe(||->anyhow::Result<jfloatArray>{
        STOP.store(false,Ordering::Relaxed);
        let dir:String=env.get_string(&d)?.into();
        let voice:String=env.get_string(&v)?.into();
        let text:String=env.get_string(&t)?.into();
        let pcm=generate(&dir,&voice,&text)?;
        let a=env.new_float_array(pcm.len() as i32)?;
        env.set_float_array_region(&a,0,&pcm)?;
        Ok(a.into_raw())
    }));
    run.ok().and_then(Result::ok).unwrap_or(std::ptr::null_mut())
}
