/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package io.quarkus.primefaces.runtime.graal;

import jakarta.el.ELResolver;
import jakarta.faces.context.FacesContext;

import org.apache.myfaces.core.extensions.quarkus.runtime.spi.QuarkusCdiELResolver;
import org.apache.myfaces.el.DefaultELResolverBuilder;

import com.oracle.svm.core.annotate.Substitute;
import com.oracle.svm.core.annotate.TargetClass;

/**
 * CDI 5 (Quarkus 4) removed {@code BeanManager.getELResolver()}, which MyFaces 4.1.x still calls in
 * {@link DefaultELResolverBuilder#getCDIELResolver(FacesContext)}. The JVM links lazily and never runs that path
 * on Quarkus, but native-image resolves the reference at build time and fails.
 * <p>
 * On Quarkus, myfaces-quarkus builds a {@code QuarkusELResolverBuilder} instead, which overrides this method to
 * return a {@link QuarkusCdiELResolver}. This substitution returns the same thing.
 * Remove it once MyFaces no longer references {@code BeanManager.getELResolver()}.
 */
@TargetClass(DefaultELResolverBuilder.class)
public final class SubstituteDefaultELResolverBuilder {

    @Substitute
    protected ELResolver getCDIELResolver(FacesContext facesContext) {
        return new QuarkusCdiELResolver();
    }
}
