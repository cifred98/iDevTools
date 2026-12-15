// Stream XAR/PBZX/odc from Android's document picker. Cache only shared inodes.
#include <lzma.h>
#include <cstdio>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <vector>
#include <unordered_map>
#include <stdexcept>
#include <sys/stat.h>
#include <unistd.h>
namespace fs=std::filesystem;
using namespace std;
void check(bool ok, const char* message="Invalid Xcode archive") {
    if(!ok) throw runtime_error(message);
}
void raw(void* out,size_t n) { check(fread(out,1,n,stdin)==n,"Incomplete Xcode archive"); }
uint64_t number() {
    unsigned char b[8]; raw(b,8);
    uint64_t n=0; for(auto c:b) n=(n<<8)|c;
    return n;
}
struct Stream {
    vector<unsigned char> decoded, packed;
    size_t cursor=0;
    uint64_t bytes=0;
    Stream() {
        char h[4]; raw(h,4); check(!memcmp(h,"xar!",4),"Choose an Xcode .xip file");
        unsigned marker=0;
        for(int i=0;i<1024*1024 && marker!=0x70627a78;i++) {
            unsigned char c; raw(&c,1); marker=(marker<<8)|c;
        }
        check(marker==0x70627a78 && number()==16777216,"Unsupported XIP format");
    }
    void block() {
        auto n=number(), m=number();
        check(n>0 && n<=16777216 && m>0 && m<=17000000);
        decoded.resize(n); cursor=0;
        if(n==m) raw(decoded.data(),n);
        else {
            packed.resize(m); raw(packed.data(),m);
            uint64_t limit=96*1024*1024;
            size_t in=0,out=0;
            check(lzma_stream_buffer_decode(&limit,0,nullptr,packed.data(),&in,m,
                decoded.data(),&out,n)==LZMA_OK && out==n && in==m,"Damaged XIP block");
        }
        bytes+=n;
        check(bytes<=40ULL<<30,"XIP exceeds supported unpacked size");
        if(bytes%(256<<20)==0) { printf("%llu\n",(unsigned long long)(bytes>>20)); fflush(stdout); }
    }
    void read(char* dst,size_t count) {
        while(count) {
            if(cursor==decoded.size()) block();
            size_t part=min(count,decoded.size()-cursor);
            if(dst) {memcpy(dst,decoded.data()+cursor,part); dst+=part;}
            cursor+=part; count-=part;
        }
    }
    string take(size_t n) {string s(n,0); read(s.data(),n); return s;}
};
size_t octal(string s) {
    check(s.find_first_not_of("01234567")==string::npos);
    return stoull(s,nullptr,8);
}
string selectPath(const string& path) {
    const string base="./Xcode.app/Contents/Developer/";
    const string sdk=base+"Platforms/iPhoneOS.platform/Developer/SDKs/iPhoneOS.sdk/";
    const string clang=base+"Toolchains/XcodeDefault.xctoolchain/usr/lib/clang/21/";
    string p;
    if(path.rfind(sdk,0)==0) p="iPhoneOS.sdk/"+path.substr(sdk.size());
    if(path.rfind(clang,0)==0) {
        auto rel=path.substr(clang.size());
        if(rel.rfind("include/",0)==0 || rel=="lib/darwin/libclang_rt.ios.a") p="lib/swift/clang/"+rel;
    }
    check(p.find("..")==string::npos && p.find('\0')==string::npos);
    return p;
}
void replaceAll(string& s,string from,string to) {
    size_t i=0;
    while((i=s.find(from,i))!=string::npos) {s.replace(i,from.size(),to); i+=to.size();}
}
int main() try {
    Stream input;
    FILE* shared=fopen("shared.tmp","w+b");
    check(shared,"Cannot create SDK cache");
    unlink("shared.tmp");
    unordered_map<string,pair<long,size_t>> index;
    vector<pair<string,string>> links;
    long end=0;
    for(int count=0;;count++) {
        check(count<1500000);
        string h=input.take(76);
        check(h.substr(0,6)=="070707","Unsupported Xcode file directory");
        auto len=octal(h.substr(59,6)), size=octal(h.substr(65));
        check(len>0 && len<=4096);
        string name=input.take(len); name.pop_back();
        if(name=="TRAILER!!!") break;
        auto mode=octal(h.substr(18,6));
        string path=selectPath(name);
        bool save=octal(h.substr(36,6))>1 && S_ISREG(mode);
        if((path.empty() && !save)||S_ISDIR(mode)){input.read(nullptr,size); continue;}
        check(S_ISREG(mode)||S_ISLNK(mode));
        string key=h.substr(6,12);
        if(path.empty() && index.count(key)) {input.read(nullptr,size); continue;}
        size_t first=min(size,size_t(10));
        string data=input.take(first);
        if(data=="NULLcanary") {
            input.read(nullptr,size-first);
            if(path.empty()) continue;
            check(index.count(key) && index.at(key).second==size,"Missing Xcode hard link");
            check(!fseek(shared,index.at(key).first,SEEK_SET));
            check(size<=128ULL<<20); data.resize(size);
            check(fread(data.data(),1,size,shared)==size);
        } else {
            if(save) {
                check(!fseek(shared,end,SEEK_SET));
                index[key]={end,size}; end+=size;
                check(fwrite(data.data(),1,first,shared)==first);
            }
            if(path.empty()) {
                for(size_t left=size-first;left;) {
                    auto part=input.take(min(left,size_t(1<<20)));
                    check(fwrite(part.data(),1,part.size(),shared)==part.size(),"Not enough storage");
                    left-=part.size();
                }
                continue;
            }
            check(size<=128ULL<<20);
            data+=input.take(size-first);
            if(save) check(fwrite(data.data()+first,1,size-first,shared)==size-first);
        }
        fs::create_directories(fs::path(path).parent_path());
        if(S_ISLNK(mode)) {
            check(!data.empty() && data[0]!='/' && data.find('\0')==string::npos);
            auto resolved=(fs::path(path).parent_path()/data).lexically_normal();
            check(!resolved.empty() && *resolved.begin()!="..");
            links.emplace_back(path,data); continue;
        }
        if(fs::path(path).extension()==".tbd") {
            replaceAll(data,", arm64e.x1-ios","");
            replaceAll(data,"[ arm64e-ios ]","[ arm64e-ios, arm64-ios ]");
            check(data.find("arm64e.x1-ios")==string::npos,"Unsupported linker metadata");
        }
        ofstream out(path,ios::binary); out.write(data.data(),size_t(data.size())); out.close();
        check(out.good(),"Failed to write SDK. Check available storage.");
    }
    fclose(shared);
    for(auto& [p,t]:links) check(!symlink(t.c_str(),p.c_str()),"Cannot restore SDK links");
    check(fs::exists("iPhoneOS.sdk/usr/lib/libSystem.tbd") &&
        fs::exists("iPhoneOS.sdk/System/Library/Frameworks/SwiftUI.framework/SwiftUI.tbd") &&
        fs::exists("lib/swift/clang/lib/darwin/libclang_rt.ios.a"),"Use Xcode 27.3 with the iPhone SDK");
    return 0;
} catch(const exception& e) {fprintf(stderr,"%s\n",e.what());return 1;}
