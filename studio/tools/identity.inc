    bool matched = false;
    for (size_t i = 0; i < jvProv["DeveloperCertificates"].size(); ++i) {
        string encoded = jvProv["DeveloperCertificates"][i].as_data();
        const unsigned char* ptr = reinterpret_cast<const unsigned char*>(encoded.data());
        X509* cert = d2i_X509(nullptr, &ptr, encoded.size());
        if (cert && X509_cmp(cert, x509Cert) == 0) matched = true;
        X509_free(cert);
    }
    if (!matched || X509_cmp_current_time(X509_get0_notAfter(x509Cert)) <= 0 ||
            X509_cmp_current_time(X509_get0_notBefore(x509Cert)) >= 0) {
        ZLog::Error("error: Certificate expired, not yet valid or not listed in this profile.\n");
        X509_free(x509Cert);
        return false;
    }
